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
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;
import java.util.logging.Level;

/**
 * EvergreenWarps — Custom Evergreen player warp plugin with Paper 26.3 Dialogs,
 * Evergreen Chest GUIs, SQLite WAL storage, public ServicesManager API, and
 * zero-data-loss PlayerWarps migration.
 */
public class EvergreenWarpsPlugin extends JavaPlugin {

    private WarpDatabase database;
    private PluginHooks hooks;
    private WarpManager warpManager;
    private WarpGuiManager guiManager;
    private WarpDialogManager dialogManager;
    private WarpPapiExpansion papiExpansion;
    private String baseCommand = "w";
    private boolean sideBySideTestMode = false;

    @Override
    public void onEnable() {
        saveDefaultConfig();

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
        hooks.init();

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
        PluginCommand warpCmd = getCommand("warp");
        PluginCommand testCmd = getCommand("tw");
        if (warpCmd != null) {
            warpCmd.setExecutor(cmd);
            warpCmd.setTabCompleter(cmd);
            baseCommand = getConfig().getString("general.command-label", "w");
        } else if (testCmd != null) {
            testCmd.setExecutor(cmd);
            testCmd.setTabCompleter(cmd);
            baseCommand = "tw";
        }
        PluginCommand catCmd = getCommand("categorizewarp");
        if (catCmd == null) {
            catCmd = getCommand("twcategorize");
        }
        if (catCmd != null) {
            catCmd.setExecutor(cmd);
            catCmd.setTabCompleter(cmd);
        }

        sideBySideTestMode = "tw".equalsIgnoreCase(baseCommand)
                || Bukkit.getPluginManager().getPlugin("PlayerWarps") != null;
        if (sideBySideTestMode) {
            getLogger().info("EvergreenWarps running in side-by-side mode (/" + baseCommand
                    + ") alongside PlayerWarps — signs and Squaremap markers are paused to prevent conflicts.");
        }

        // Register PlaceholderAPI expansion if installed
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            papiExpansion = new WarpPapiExpansion(this, warpManager);
            papiExpansion.register();
        }

        // Periodic sponsor expiry, daily spotlight refresh, and 30-day monthly visits check (every 60 seconds)
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            warpManager.expireFinishedSponsors();
            warpManager.refreshDailySpotlight(false);
            warpManager.checkMonthlyVisitsPurge();
        }, 20L * 60, 20L * 60);

        // Periodic SquareMap marker refresh (skipped in side-by-side test mode)
        if (!sideBySideTestMode) {
            long mapIntervalSec = Math.max(30L, getConfig().getLong("map-markers.update-interval-seconds", 120L));
            Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> warpManager.scheduleMapRefresh(), 20L * 10, 20L * mapIntervalSec);
        }

        getLogger().info("EvergreenWarps enabled with " + warpManager.getAllWarps().size()
                + " warps (" + warpManager.getActiveSponsors().size() + " active sponsors).");
    }

    @Override
    public void onDisable() {
        Bukkit.getServicesManager().unregisterAll(this);
        if (papiExpansion != null) {
            try { papiExpansion.unregister(); } catch (Throwable ignored) {}
        }
        if (hooks != null) {
            hooks.cleanupSquaremap();
        }
        if (warpManager != null) {
            warpManager.shutdown();
        }
        if (database != null) {
            database.close();
        }
    }

    public WarpDatabase getDatabase() { return database; }
    public PluginHooks getHooks() { return hooks; }
    public WarpManager getWarpManager() { return warpManager; }
    public WarpGuiManager getGuiManager() { return guiManager; }
    public WarpDialogManager getDialogManager() { return dialogManager; }
    public String getBaseCommand() { return baseCommand; }
    public boolean isSideBySideTestMode() { return sideBySideTestMode; }
}
