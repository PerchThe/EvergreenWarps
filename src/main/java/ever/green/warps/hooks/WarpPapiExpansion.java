package ever.green.warps.hooks;

import ever.green.warps.EvergreenWarpsPlugin;
import ever.green.warps.manager.WarpManager;
import ever.green.warps.model.PlayerWarp;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Optional;

/**
 * PlaceholderAPI expansion providing %evergreenwarps_*% placeholders.
 *
 * Supported placeholders:
 * - %evergreenwarps_count%          -> player's owned warp count
 * - %evergreenwarps_limit%          -> player's warp limit (or "∞")
 * - %evergreenwarps_total%          -> total server warps
 * - %evergreenwarps_visits_<warp>%  -> visit count for a warp
 * - %evergreenwarps_rating_<warp>%  -> average rating (e.g. 4.8) for a warp
 * - %evergreenwarps_owner_<warp>%   -> owner name for a warp
 */
public class WarpPapiExpansion extends PlaceholderExpansion {

    private final EvergreenWarpsPlugin plugin;
    private final WarpManager warps;

    public WarpPapiExpansion(EvergreenWarpsPlugin plugin, WarpManager warps) {
        this.plugin = plugin;
        this.warps = warps;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "evergreenwarps";
    }

    @Override
    public @NotNull String getAuthor() {
        return "KayaLambrex";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer offlinePlayer, @NotNull String params) {
        if (!plugin.isEnabled()) return null;
        String lower = params.toLowerCase(Locale.ROOT);
        if (lower.equals("total")) {
            return String.valueOf(warps.getAllWarps().size());
        }
        if (lower.equals("public")) {
            return String.valueOf(warps.getPublicWarpCount());
        }
        if (lower.equals("sponsors")) {
            return String.valueOf(warps.getActiveSponsors().size());
        }
        if (lower.equals("count") && offlinePlayer != null) {
            return String.valueOf(warps.getWarpsByOwner(offlinePlayer.getUniqueId()).size());
        }
        if (lower.equals("limit") && offlinePlayer instanceof Player p) {
            int limit = warps.getWarpLimit(p);
            return limit == Integer.MAX_VALUE ? "∞" : String.valueOf(limit);
        }
        if (lower.startsWith("monthly_visits_")) {
            Optional<PlayerWarp> opt = warps.getWarp(params.substring("monthly_visits_".length()));
            return opt.map(w -> String.valueOf(w.getMonthlyVisits())).orElse("0");
        }
        if (lower.startsWith("visits_")) {
            Optional<PlayerWarp> opt = warps.getWarp(params.substring("visits_".length()));
            return opt.map(w -> String.valueOf(w.getVisits())).orElse("0");
        }
        if (lower.startsWith("rating_")) {
            Optional<PlayerWarp> opt = warps.getWarp(params.substring("rating_".length()));
            return opt.map(w -> String.format(Locale.US, "%.1f", w.getAverageRating())).orElse("0.0");
        }
        if (lower.startsWith("owner_")) {
            Optional<PlayerWarp> opt = warps.getWarp(params.substring("owner_".length()));
            return opt.map(PlayerWarp::getOwnerName).orElse("Unknown");
        }
        return null;
    }
}
