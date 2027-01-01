package ever.green.warps.hooks;

import com.earth2me.essentials.Essentials;
import com.earth2me.essentials.User;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import ever.green.warps.EvergreenWarpsPlugin;
import ever.green.warps.model.PlayerWarp;
import ever.green.warps.util.TextUtil;
import me.ryanhamshire.GriefPrevention.Claim;
import me.ryanhamshire.GriefPrevention.ClaimPermission;
import me.ryanhamshire.GriefPrevention.GriefPrevention;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import xyz.jpenilla.squaremap.api.Key;
import xyz.jpenilla.squaremap.api.MapWorld;
import xyz.jpenilla.squaremap.api.Point;
import xyz.jpenilla.squaremap.api.SimpleLayerProvider;
import xyz.jpenilla.squaremap.api.SquaremapProvider;
import xyz.jpenilla.squaremap.api.WorldIdentifier;
import xyz.jpenilla.squaremap.api.marker.Marker;
import xyz.jpenilla.squaremap.api.marker.MarkerOptions;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Soft-dependency integrations for Vault, GriefPrevention, WorldGuard, Essentials, SquareMap, and PerchExtras.
 * Every hook degrades gracefully if the target plugin is not installed.
 */
public class PluginHooks {

    private static final NamespacedKey PDC_SOUND_TELEPORT = new NamespacedKey("evergreen", "sound_teleport");
    private static final NamespacedKey PDC_SOUND_MENU = new NamespacedKey("evergreen", "sound_menu");
    private static final NamespacedKey PDC_PARTICLE_TELEPORT = new NamespacedKey("evergreen", "particle_teleport");

    private final EvergreenWarpsPlugin plugin;
    private Economy economy;
    private boolean griefPreventionPresent;
    private boolean worldGuardPresent;
    private boolean essentialsPresent;
    private boolean squaremapPresent;

    // SquareMap layer providers per world name
    private final Map<String, SimpleLayerProvider> mapLayers = new HashMap<>();
    private static final Key WARP_LAYER_KEY = Key.of("evergreenwarps");

    // Reload-safe reflection caches for EvergreenShopFinder
    private volatile Plugin cachedShopFinderPlugin;
    private volatile Method mIsExcluded, mAddExcluded, mRemoveExcluded;

    public PluginHooks(EvergreenWarpsPlugin plugin) {
        this.plugin = plugin;
    }

    public void init(boolean skipSquaremap) {
        setupVault();
        griefPreventionPresent = Bukkit.getPluginManager().isPluginEnabled("GriefPrevention");
        worldGuardPresent = Bukkit.getPluginManager().isPluginEnabled("WorldGuard");
        essentialsPresent = Bukkit.getPluginManager().isPluginEnabled("Essentials");
        squaremapPresent = !skipSquaremap && Bukkit.getPluginManager().isPluginEnabled("squaremap");
        if (squaremapPresent && plugin.getConfig().getBoolean("map-markers.squaremap-enabled", true)) {
            setupSquaremapLayers();
        }
    }

    private void setupVault() {
        if (!Bukkit.getPluginManager().isPluginEnabled("Vault")) return;
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp != null) {
            economy = rsp.getProvider();
        }
    }

    // ---- Economy ----

    public boolean hasEconomy() {
        return economy != null;
    }

    public boolean hasBalance(OfflinePlayer player, double amount) {
        if (economy == null || amount <= 0) return true;
        return economy.has(player, amount);
    }

    public boolean withdraw(OfflinePlayer player, double amount) {
        if (economy == null || amount <= 0) return true;
        return economy.withdrawPlayer(player, amount).transactionSuccess();
    }

    public void deposit(OfflinePlayer player, double amount) {
        if (economy == null || amount <= 0) return;
        economy.depositPlayer(player, amount);
    }

    public String formatMoney(double amount) {
        if (economy != null) {
            try {
                return economy.format(amount);
            } catch (Throwable ignored) {}
        }
        return String.format(Locale.US, "$%,.2f", amount);
    }

    // ---- Protection checks ----

    /**
     * Checks whether a player is allowed to create/relocate a warp at the given location
     * based on GriefPrevention trust and WorldGuard build permissions.
     *
     * @return null if allowed, or an error message if blocked.
     */
    public String checkLocationPermission(Player player, Location loc) {
        if (player.hasPermission("pw.admin.bypass") || player.hasPermission("pw.admin.*")) return null;

        if (griefPreventionPresent && plugin.getConfig().getBoolean("general.require-griefprevention-trust", true)) {
            try {
                Claim claim = GriefPrevention.instance.dataStore.getClaimAt(loc, false, null);
                if (claim != null) {
                    var deny = claim.checkPermission(player, ClaimPermission.Build, null);
                    if (deny != null) {
                        return "You need build trust in this claim to set a warp here.";
                    }
                }
            } catch (Throwable ignored) {}
        }

        if (worldGuardPresent) {
            try {
                LocalPlayer lp = WorldGuardPlugin.inst().wrapPlayer(player);
                RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
                if (!query.testBuild(BukkitAdapter.adapt(loc), lp, Flags.BUILD)) {
                    return "You don't have permission to set a warp in this protected region.";
                }
            } catch (Throwable ignored) {}
        }

        return null;
    }

    // ---- Essentials /back ----

    public void saveBackLocation(Player player) {
        if (!essentialsPresent) return;
        try {
            Plugin p = Bukkit.getPluginManager().getPlugin("Essentials");
            if (p instanceof Essentials ess) {
                User user = ess.getUser(player);
                if (user != null) {
                    user.setLastLocation(player.getLocation());
                }
            }
        } catch (Throwable ignored) {}
    }

    // ---- PerchExtras sound & particle preferences (direct PDC read, reload-proof) ----

    public boolean shouldPlayTeleportSound(Player player) {
        if (!plugin.getConfig().getBoolean("effects.teleport-chime", true)) return false;
        return readEvergreenBoolPref(player, PDC_SOUND_TELEPORT, true);
    }

    public boolean shouldPlayMenuSound(Player player) {
        return readEvergreenBoolPref(player, PDC_SOUND_MENU, true);
    }

    public boolean shouldShowTeleportParticles(Player player) {
        if (!plugin.getConfig().getBoolean("effects.teleport-sparkles", true)) return false;
        return readEvergreenBoolPref(player, PDC_PARTICLE_TELEPORT, true);
    }

    /**
     * Checks whether the warp owner wants to receive visit notifications.
     * Respects both explicit negation of {@code pw.warp.notify} and the /toggle
     * {@code dm.toggle.warpnotify} opt-out permission (matching PreferencesDialogModule).
     */
    public boolean shouldNotifyWarpVisit(Player owner) {
        if (owner == null || !owner.isOnline()) return false;
        if (!owner.hasPermission("pw.warp.notify")) return false;
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                String res = me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(
                        owner, "%luckperms_has_permission_dm.toggle.warpnotify%");
                if (res != null && !res.contains("%")) {
                    return !"yes".equalsIgnoreCase(res.trim());
                }
            } catch (Throwable ignored) {}
        }
        return !(owner.isPermissionSet("dm.toggle.warpnotify") && owner.hasPermission("dm.toggle.warpnotify"));
    }

    private static boolean readEvergreenBoolPref(Player player, NamespacedKey key, boolean def) {
        if (player == null) return def;
        Byte val = player.getPersistentDataContainer().get(key, PersistentDataType.BYTE);
        if (val == null) return def;
        return val == (byte) 1;
    }

    // ---- Online / Vanish Check (never leaks vanished staff) ----

    public boolean isPlayerVisibleOnline(Player viewer, UUID targetUuid) {
        if (targetUuid == null) return false;
        Player target = Bukkit.getPlayer(targetUuid);
        if (target == null || !target.isOnline()) return false;
        if (viewer != null && !viewer.canSee(target)) return false;
        if (essentialsPresent) {
            try {
                Plugin p = Bukkit.getPluginManager().getPlugin("Essentials");
                if (p instanceof Essentials ess) {
                    User user = ess.getUser(target);
                    if (user != null && user.isVanished()) {
                        return viewer != null && viewer.hasPermission("essentials.vanish.see");
                    }
                }
            } catch (Throwable ignored) {}
        }
        return true;
    }

    // ---- EvergreenShopFinder /wtb Exclusion Toggle (reload-safe reflection) ----

    private boolean ensureShopFinderHook() {
        Plugin sf = Bukkit.getPluginManager().getPlugin("EvergreenShopFinder");
        if (sf == null || !sf.isEnabled()) {
            cachedShopFinderPlugin = null;
            return false;
        }
        if (cachedShopFinderPlugin == sf && mIsExcluded != null) return true;
        try {
            Class<?> cls = Class.forName("me.perch.shopfinder.utils.ExcludedWarpsUtil", true, sf.getClass().getClassLoader());
            mIsExcluded = cls.getMethod("isExcluded", String.class);
            mAddExcluded = cls.getMethod("addExcludedWarp", String.class);
            mRemoveExcluded = cls.getMethod("removeExcludedWarp", String.class);
            cachedShopFinderPlugin = sf;
            return true;
        } catch (Throwable ignored) {
            cachedShopFinderPlugin = null;
            return false;
        }
    }

    public boolean isShopFinderAvailable() {
        return ensureShopFinderHook();
    }

    public boolean isExcludedFromWtb(String warpName) {
        if (warpName == null || !ensureShopFinderHook()) return false;
        try {
            return (boolean) mIsExcluded.invoke(null, warpName);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public boolean setExcludedFromWtb(String warpName, boolean excluded) {
        if (warpName == null || !ensureShopFinderHook()) return false;
        try {
            if (excluded) mAddExcluded.invoke(null, warpName);
            else mRemoveExcluded.invoke(null, warpName);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ---- SquareMap markers ----

    private void setupSquaremapLayers() {
        try {
            String label = plugin.getConfig().getString("map-markers.layer-label", "Player Warps");
            for (MapWorld mapWorld : SquaremapProvider.get().mapWorlds()) {
                if (mapWorld.layerRegistry().hasEntry(WARP_LAYER_KEY)) {
                    mapWorld.layerRegistry().unregister(WARP_LAYER_KEY);
                }
                SimpleLayerProvider provider = SimpleLayerProvider.builder(label)
                        .showControls(true)
                        .defaultHidden(false)
                        .layerPriority(5)
                        .zIndex(250)
                        .build();
                mapWorld.layerRegistry().register(WARP_LAYER_KEY, provider);
                WorldIdentifier id = mapWorld.identifier();
                mapLayers.put(id.value().toLowerCase(Locale.ROOT), provider);
                // Also map by bukkit world name
                org.bukkit.World bw = Bukkit.getWorld(id.value());
                if (bw != null) {
                    mapLayers.put(bw.getName().toLowerCase(Locale.ROOT), provider);
                }
            }
        } catch (Throwable ignored) {}
    }

    public void refreshMapMarkers(Collection<PlayerWarp> warps) {
        if (!squaremapPresent || mapLayers.isEmpty()) return;
        try {
            for (SimpleLayerProvider provider : mapLayers.values()) {
                provider.clearMarkers();
            }
            for (PlayerWarp warp : warps) {
                if (warp.isLocked() || warp.isHiddenOnMap() || warp.hasPassword() || warp.isWhitelistEnabled()) continue;
                SimpleLayerProvider provider = mapLayers.get(warp.getWorld().toLowerCase(Locale.ROOT));
                if (provider == null) continue;

                String tooltip = "<b>/" + plugin.getBaseCommand() + " " + escapeHtml(warp.getName()) + "</b>"
                        + "<br>Owner: " + escapeHtml(warp.getOwnerName())
                        + "<br>Category: " + escapeHtml(warp.getCategory().getDisplayName())
                        + "<br>Visits: " + warp.getVisits();
                if (warp.getDescription() != null && !warp.getDescription().isBlank()) {
                    tooltip += "<br><i>" + escapeHtml(TextUtil.stripColors(warp.getDescription())) + "</i>";
                }

                Marker marker = Marker.circle(Point.of(warp.getX(), warp.getZ()), 3.5);
                marker.markerOptions(MarkerOptions.builder()
                        .hoverTooltip(tooltip)
                        .strokeColor(new java.awt.Color(0x48, 0xAB, 0x76))
                        .fillColor(new java.awt.Color(0x7D, 0xB5, 0x97))
                        .fillOpacity(0.75)
                        .build());

                provider.addMarker(Key.of("warp_" + warp.getId()), marker);
            }
        } catch (Throwable ignored) {}
    }

    public void cleanupSquaremap() {
        if (!squaremapPresent) return;
        try {
            for (MapWorld mapWorld : SquaremapProvider.get().mapWorlds()) {
                if (mapWorld.layerRegistry().hasEntry(WARP_LAYER_KEY)) {
                    mapWorld.layerRegistry().unregister(WARP_LAYER_KEY);
                }
            }
        } catch (Throwable ignored) {}
        mapLayers.clear();
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
