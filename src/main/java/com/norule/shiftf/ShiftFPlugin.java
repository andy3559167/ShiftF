package com.norule.shiftf;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.bstats.bukkit.Metrics;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class ShiftFPlugin extends JavaPlugin implements Listener {

    private static final String USE_PERMISSION = "shiftf.use";
    private static final String RELOAD_PERMISSION = "shiftf.command.reload";
    private static final String PLAYER_PREFIX = "[player]";
    private static final String CONSOLE_PREFIX = "[console]";
    private static final int BSTATS_PLUGIN_ID = 30595;
    private static final boolean FOLIA = isFoliaServer();

    private boolean cancelHandSwap;
    private List<String> triggerCommands;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadPluginConfig();
        new Metrics(this, BSTATS_PLUGIN_ID);
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("ShiftF enabled on " + (FOLIA ? "Folia" : "Spigot/Paper") + " using Spigot 1.21 API.");
    }

    public void reloadPluginConfig() {
        reloadConfig();

        FileConfiguration config = getConfig();
        this.cancelHandSwap = config.getBoolean("cancel-hand-swap", true);
        this.triggerCommands = new ArrayList<>(config.getStringList("trigger-commands"));
    }

    @EventHandler
    public void onPlayerSwapHandItems(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (!player.isSneaking()) {
            return;
        }

        if (!player.hasPermission(USE_PERMISSION)) {
            return;
        }

        if (cancelHandSwap) {
            event.setCancelled(true);
        }

        if (triggerCommands.isEmpty()) {
            return;
        }

        for (String rawCommand : triggerCommands) {
            scheduleConfiguredCommand(player, rawCommand);
        }
    }

    private void scheduleConfiguredCommand(Player player, String rawCommand) {
        if (rawCommand == null) {
            return;
        }

        ConfiguredCommand command = parseConfiguredCommand(player, rawCommand);
        if (command == null) {
            return;
        }

        if (command.runAsConsole()) {
            runConsoleTask(() -> dispatchCommand(Bukkit.getConsoleSender(), command.command()));
            return;
        }

        runPlayerTask(player, () -> dispatchCommand(player, command.command()));
    }

    private ConfiguredCommand parseConfiguredCommand(Player player, String rawCommand) {
        String commandLine = replacePlaceholders(player, rawCommand.trim());
        if (commandLine.isEmpty()) {
            return null;
        }

        if (startsWithIgnoreCase(commandLine, PLAYER_PREFIX)) {
            String command = stripLeadingSlash(commandLine.substring(PLAYER_PREFIX.length()).trim());
            return command.isEmpty() ? null : new ConfiguredCommand(false, command);
        }

        if (startsWithIgnoreCase(commandLine, CONSOLE_PREFIX)) {
            String command = stripLeadingSlash(commandLine.substring(CONSOLE_PREFIX.length()).trim());
            return command.isEmpty() ? null : new ConfiguredCommand(true, command);
        }

        String command = stripLeadingSlash(commandLine);
        return command.isEmpty() ? null : new ConfiguredCommand(false, command);
    }

    private void dispatchCommand(CommandSender sender, String command) {
        if (command.isEmpty()) {
            return;
        }

        Bukkit.dispatchCommand(sender, command);
    }

    private String replacePlaceholders(Player player, String input) {
        return input
                .replace("%player%", player.getName())
                .replace("%player_name%", player.getName())
                .replace("%player_uuid%", player.getUniqueId().toString());
    }

    private boolean startsWithIgnoreCase(String input, String prefix) {
        return input.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private String stripLeadingSlash(String command) {
        if (command.startsWith("/")) {
            return command.substring(1);
        }
        return command;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("shiftf")) {
            return false;
        }

        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission(RELOAD_PERMISSION)) {
                sender.sendMessage(ChatColor.RED + "You do not have permission to use this command.");
                return true;
            }

            reloadPluginConfig();
            sender.sendMessage(ChatColor.GREEN + "ShiftF configuration reloaded.");
            return true;
        }

        sender.sendMessage(ChatColor.YELLOW + "Usage: /" + label + " reload");
        return true;
    }

    private void runConsoleTask(Runnable task) {
        if (!FOLIA) {
            Bukkit.getScheduler().runTask(this, task);
            return;
        }

        try {
            Object scheduler = Bukkit.class.getMethod("getGlobalRegionScheduler").invoke(null);
            Method runMethod = scheduler.getClass().getMethod("run", org.bukkit.plugin.Plugin.class, Consumer.class);
            runMethod.invoke(scheduler, this, (Consumer<Object>) scheduledTask -> task.run());
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Failed to schedule Folia global task.", exception);
        }
    }

    private void runPlayerTask(Player player, Runnable task) {
        if (!FOLIA) {
            Bukkit.getScheduler().runTask(this, task);
            return;
        }

        try {
            Object scheduler = player.getClass().getMethod("getScheduler").invoke(player);
            Method runMethod = findEntitySchedulerRunMethod(scheduler.getClass());
            runMethod.invoke(scheduler, this, (Consumer<Object>) scheduledTask -> task.run(), null);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Failed to schedule Folia player task.", exception);
        }
    }

    private Method findEntitySchedulerRunMethod(Class<?> schedulerClass) throws NoSuchMethodException {
        for (Method method : schedulerClass.getMethods()) {
            if (!method.getName().equals("run")) {
                continue;
            }

            Class<?>[] parameterTypes = method.getParameterTypes();
            if (parameterTypes.length == 3
                    && org.bukkit.plugin.Plugin.class.isAssignableFrom(parameterTypes[0])
                    && Consumer.class.isAssignableFrom(parameterTypes[1])
                    && Runnable.class.isAssignableFrom(parameterTypes[2])) {
                return method;
            }
        }

        throw new NoSuchMethodException("Unable to find Folia entity scheduler run method.");
    }

    private static boolean isFoliaServer() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    private record ConfiguredCommand(boolean runAsConsole, String command) {
    }
}
