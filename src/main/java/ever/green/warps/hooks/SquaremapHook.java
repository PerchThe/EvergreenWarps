package ever.green.warps.hooks;

import ever.green.warps.EvergreenWarpsPlugin;
import ever.green.warps.model.PlayerWarp;
import ever.green.warps.util.TextUtil;
import org.bukkit.Bukkit;
import xyz.jpenilla.squaremap.api.Key;
import xyz.jpenilla.squaremap.api.MapWorld;
import xyz.jpenilla.squaremap.api.Point;
import xyz.jpenilla.squaremap.api.SimpleLayerProvider;
import xyz.jpenilla.squaremap.api.SquaremapProvider;
import xyz.jpenilla.squaremap.api.WorldIdentifier;
import xyz.jpenilla.squaremap.api.marker.Marker;
import xyz.jpenilla.squaremap.api.marker.MarkerOptions;

import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Isolated Squaremap integration so EvergreenWarps never loads Squaremap classes
 * when Squaremap is absent or failed to enable.
 */
final class SquaremapHook {

    private static final Key WARP_LAYER_KEY = Key.of("evergreenwarps");

    private final EvergreenWarpsPlugin plugin;
    private final Map<String, SimpleLayerProvider> mapLayers = new HashMap<>();

    SquaremapHook(EvergreenWarpsPlugin plugin) {
        this.plugin = plugin;
    }

    void setupLayers() {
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
                org.bukkit.World bw = Bukkit.getWorld(id.value());
                if (bw != null) {
                    mapLayers.put(bw.getName().toLowerCase(Locale.ROOT), provider);
                }
            }
        } catch (Throwable ignored) {}
    }

    void refreshMarkers(Collection<PlayerWarp> warps) {
        if (mapLayers.isEmpty()) return;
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

    void cleanup() {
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
