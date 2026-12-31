package ever.green.warps;

import ever.green.warps.api.EvergreenWarpsAPI;
import ever.green.warps.command.WarpCommand;
import ever.green.warps.dialog.WarpDialogManager;
import ever.green.warps.gui.WarpGuiManager;
import ever.green.warps.hooks.PluginHooks;
import ever.green.warps.hooks.WarpPapiExpansion;
import ever.green.warps.listener.WarpSignListener;
import ever.green.warps.manager.WarpManager;
import ever.green.warps.storage.WarpDatabase;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;
import java.util.logging.Level;

/**
 * EvergreenWarps — Custom Evergreen player warp plugin with Paper 26.3 Dialogs,
 * Evergreen Chest GUIs, SQLite WAL storage, public ServicesManager API, and
 * zero-data-loss PlayerWarps migration.
 *
 * Fully hot-swappable via PlugManX (clean teardown of tasks, listeners, open GUIs/dialogs,
 * PlaceholderAPI expansion, ServicesManager, Squaremap layers, DB executor, and SQLite WAL).
 */
public class EvergreenWarpsPlugin extends JavaPlugin {

    private WarpDatabase database;
    private PluginHooks hooks;
    private WarpManager warpManager;
    private WarpGuiManager guiManager;
    private WarpDialogManager dialogManager;
    private WarpCommand warpCommand;
    private WarpPapiExpansion papiExpansion;
    private final java.util.List<org.bukkit.scheduler.BukkitTask> scheduledTasks = new java.util.ArrayList<>();
    private String baseCommand = "w";
    private boolean sideBySideTestMode = false;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        // Detect side-by-side /tw mode up front so Squaremap & signs are never touched during init
        PluginCommand warpCmd = getCommand("warp");
        PluginCommand testCmd = getCommand("tw");
        if (warpCmd != null) {
            baseCommand = getConfig().getString("general.command-label", "w");
        } else if (testCmd != null) {
            baseCommand = "tw";
        }
        sideBySideTestMode = "tw".equalsIgnoreCase(baseCommand)
                || Bukkit.getPluginManager().getPlugin("PlayerWarps") != null;

        File dbFile = new File(getDataFolder(), "warps.db");
        database = new WarpDatabase(dbFile);
        try {
            database.init();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Failed to initialize EvergreenWarps SQLite database!", e);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        hooks = new PluginHooks(this);
        hooks.init(sideBySideTestMode);

        warpManager = new WarpManager(this, database, hooks);
        try {
            warpManager.reloadFromDatabase();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Failed to load warps from database!", e);
        }

        guiManager = new WarpGuiManager(this, warpManager);
        dialogManager = new WarpDialogManager(this, warpManager);

        // Register public API service for EvergreenShopFinder, PrettyMap, etc.
        Bukkit.getServicesManager().register(EvergreenWarpsAPI.class, warpManager, this, ServicePriority.Normal);

        // Register listeners
        Bukkit.getPluginManager().registerEvents(guiManager, this);
        Bukkit.getPluginManager().registerEvents(new WarpSignListener(this, warpManager), this);

        // Register commands (supports both production /warp and side-by-side test /tw builds)
        WarpCommand cmd = new WarpCommand(this, warpManager);
        this.warpCommand = cmd;
        if (warpCmd != null) {
            warpCmd.setExecutor(cmd);
            warpCmd.setTabCompleter(cmd);
        } else if (testCmd != null) {
            testCmd.setExecutor(cmd);
            testCmd.setTabCompleter(cmd);
        }
        PluginCommand catCmd = getCommand("categorizewarp");
        if (catCmd == null) {
            catCmd = getCommand("twcategorize");
        }
        if (catCmd != null) {
            catCmd.setExecutor(cmd);
            catCmd.setTabCompleter(cmd);
        }

        if (sideBySideTestMode) {
            getLogger().info("EvergreenWarps running in side-by-side mode (/" + baseCommand
                    + ") alongside PlayerWarps — signs and Squaremap markers are paused to prevent conflicts.");
        }

        // Register PlaceholderAPI expansion cleanly (replace any stale expansion after hot-swap)
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                var existing = me.clip.placeholderapi.PlaceholderAPIPlugin.getInstance()
                        .getLocalExpansionManager().getExpansion("evergreenwarps");
                if (existing != null) existing.unregister();
            } catch (Throwable ignored) {}
            papiExpansion = new WarpPapiExpansion(this, warpManager);
            papiExpansion.register();
        }

        // Periodic sponsor expiry, daily spotlight refresh, and 30-day monthly visits check (every 60 seconds)
        scheduledTasks.add(Bukkit.getScheduler().runTaskTimer(this, () -> {
            warpManager.expireFinishedSponsors();
            warpManager.refreshDailySpotlight(false);
            warpManager.checkMonthlyVisitsPurge();
        }, 20L * 60, 20L * 60));

        // Periodic async stocked shop count refresh for QuickShop-Hikari integration (5s after boot, then every 90s)
        scheduledTasks.add(Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> warpManager.refreshStockedShopsNow(), 20L * 5, 20L * 90));

        // Periodic SquareMap marker refresh (skipped in side-by-side test mode)
        if (!sideBySideTestMode) {
            long mapIntervalSec = Math.max(30L, getConfig().getLong("map-markers.update-interval-seconds", 120L));
            scheduledTasks.add(Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> warpManager.scheduleMapRefresh(), 20L * 10, 20L * mapIntervalSec));
        }

        // Refresh Brigadier command tree & claim production warp aliases (critical for PlugManX hot-swap & EssentialsX priority!)
        if (!sideBySideTestMode) {
            claimProductionCommands(warpCmd, catCmd);
        }
        try {
            java.lang.reflect.Method sync = Bukkit.getServer().getClass().getMethod("syncCommands");
            sync.invoke(Bukkit.getServer());
        } catch (Throwable ignored) {}
        for (Player online : Bukkit.getOnlinePlayers()) {
            try { online.updateCommands(); } catch (Throwable ignored) {}
        }

        getLogger().info("EvergreenWarps enabled with " + warpManager.getAllWarps().size()
                + " warps (" + warpManager.getActiveSponsors().size() + " active sponsors).");
    }

    private void claimProductionCommands(PluginCommand warpCmd, PluginCommand catCmd) {
        try {
            java.util.Map<String, org.bukkit.command.Command> known = Bukkit.getCommandMap().getKnownCommands();
            if (warpCmd != null) {
                for (String alias : new String[]{"warp", "w", "pw", "pwarp", "playerwarps", "wapr",
                        "evergreenwarps:warp", "evergreenwarps:w", "evergreenwarps:pw",
                        "evergreenwarps:pwarp", "evergreenwarps:playerwarps", "evergreenwarps:wapr"}) {
                    known.put(alias, warpCmd);
                }
            }
            if (catCmd != null) {
                known.put("categorizewarp", catCmd);
                known.put("evergreenwarps:categorizewarp", catCmd);
            }
        } catch (Throwable t) {
            getLogger().warning("Could not bind production warp aliases in CommandMap: " + t.getMessage());
        }
    }

    @Override
    public void onDisable() {
        // 1. Signal shutdown & cancel all scheduled tasks and Bukkit event listeners first
        if (warpManager != null) {
            warpManager.markShuttingDown();
        }
        for (org.bukkit.scheduler.BukkitTask t : scheduledTasks) {
            try { if (t != null) t.cancel(); } catch (Throwable ignored) {}
        }
        scheduledTasks.clear();
        Bukkit.getScheduler().cancelTasks(this);
        HandlerList.unregisterAll(this);

        // 2. Close any open EvergreenWarps chest GUIs & Paper Dialogs so no stale-ClassLoader screens remain
        if (guiManager != null) {
            try { guiManager.closeAllOpenGuis(); } catch (Throwable ignored) {}
        }
        if (dialogManager != null) {
            try { dialogManager.closeAllOpenDialogs(); } catch (Throwable ignored) {}
        }

        // 3. Unregister external hooks & services
        Bukkit.getServicesManager().unregisterAll(this);
        if (papiExpansion != null) {
            try { papiExpansion.unregister(); } catch (Throwable ignored) {}
            papiExpansion = null;
        }
        if (hooks != null && !sideBySideTestMode) {
            hooks.cleanupSquaremap();
        }

        // 4. Drain async DB executor, then checkpoint & close SQLite cleanly
        if (warpManager != null) {
            warpManager.shutdown();
            warpManager = null;
        }
        if (database != null) {
            database.close();
            database = null;
        }
        guiManager = null;
        dialogManager = null;
        hooks = null;
    }

    public WarpDatabase getDatabase() { return database; }
    public PluginHooks getHooks() { return hooks; }
    public WarpManager getWarpManager() { return warpManager; }
    public WarpGuiManager getGuiManager() { return guiManager; }
    public WarpDialogManager getDialogManager() { return dialogManager; }
    public WarpCommand getWarpCommand() { return warpCommand; }
    public String getBaseCommand() { return baseCommand; }
    public boolean isSideBySideTestMode() { return sideBySideTestMode; }
}
