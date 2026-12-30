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
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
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
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Soft-dependency integrations for Vault, GriefPrevention, WorldGuard, Essentials, SquareMap, and PerchExtras.
 * Every hook degrades gracefully if the target plugin is not installed.
 */
public class PluginHooks {

    private final EvergreenWarpsPlugin plugin;
    private Economy economy;
    private boolean griefPreventionPresent;
    private boolean worldGuardPresent;
    private boolean essentialsPresent;
    private boolean squaremapPresent;

    // Reflection cache for PerchExtras PlayerEffectsModule sound/particle prefs
    private Object perchEffectsModule;
    private Method soundPrefMethod;
    private Method particlePrefMethod;

    // SquareMap layer providers per world name
    private final Map<String, SimpleLayerProvider> mapLayers = new HashMap<>();
    private static final Key WARP_LAYER_KEY = Key.of("evergreenwarps");

    public PluginHooks(EvergreenWarpsPlugin plugin) {
        this.plugin = plugin;
    }

    public void init() {
        setupVault();
        griefPreventionPresent = Bukkit.getPluginManager().isPluginEnabled("GriefPrevention");
        worldGuardPresent = Bukkit.getPluginManager().isPluginEnabled("WorldGuard");
        essentialsPresent = Bukkit.getPluginManager().isPluginEnabled("Essentials");
        squaremapPresent = Bukkit.getPluginManager().isPluginEnabled("squaremap");
        setupPerchExtras();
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

    private void setupPerchExtras() {
        Plugin px = Bukkit.getPluginManager().getPlugin("PerchExtras");
        if (px == null || !px.isEnabled()) return;
        try {
            Method getter = px.getClass().getMethod("getPlayerEffectsModule");
            Object module = getter.invoke(px);
            if (module != null) {
                perchEffectsModule = module;
                for (Method m : module.getClass().getMethods()) {
                    if (m.getName().equals("isSoundEnabled") && m.getParameterCount() == 2) {
                        soundPrefMethod = m;
                    } else if (m.getName().equals("isParticleEnabled") && m.getParameterCount() == 2) {
                        particlePrefMethod = m;
                    }
                }
            }
        } catch (Throwable ignored) {}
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
        if (player.hasPermission("pw.admin.bypass")) return null;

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

    // ---- PerchExtras sound & particle preferences ----

    public boolean shouldPlayTeleportSound(Player player) {
        if (!plugin.getConfig().getBoolean("effects.teleport-chime", true)) return false;
        return checkPerchPref(soundPrefMethod, player, "TELEPORT", true);
    }

    public boolean shouldShowTeleportParticles(Player player) {
        if (!plugin.getConfig().getBoolean("effects.teleport-sparkles", true)) return false;
        return checkPerchPref(particlePrefMethod, player, "TELEPORT", true);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private boolean checkPerchPref(Method method, Player player, String enumName, boolean fallback) {
        if (perchEffectsModule == null || method == null) return fallback;
        try {
            Class<?> paramType = method.getParameterTypes()[1];
            Object arg;
            if (paramType.isEnum()) {
                arg = Enum.valueOf((Class<Enum>) paramType, enumName);
            } else {
                arg = enumName;
            }
            Object result = method.invoke(perchEffectsModule, player, arg);
            if (result instanceof Boolean b) return b;
        } catch (Throwable ignored) {}
        return fallback;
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
                if (warp.isLocked() || warp.hasPassword() || warp.isWhitelistEnabled()) continue;
                SimpleLayerProvider provider = mapLayers.get(warp.getWorld().toLowerCase(Locale.ROOT));
                if (provider == null) continue;

                String tooltip = "<b>/w " + escapeHtml(warp.getName()) + "</b>"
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
