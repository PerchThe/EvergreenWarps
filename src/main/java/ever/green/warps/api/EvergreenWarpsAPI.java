package ever.green.warps.api;

import ever.green.warps.model.PlayerWarp;
import ever.green.warps.model.WarpCategory;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Public service API registered with Bukkit's ServicesManager.
 * Consumers (e.g. EvergreenShopFinder, PrettyMap, PerchExtras) can obtain an instance via:
 * {@code Bukkit.getServicesManager().load(EvergreenWarpsAPI.class)}
 */
public interface EvergreenWarpsAPI {

    Collection<PlayerWarp> getAllWarps();

    Optional<PlayerWarp> getWarp(String name);

    Optional<PlayerWarp> getWarpById(int id);

    List<PlayerWarp> getWarpsByOwner(UUID ownerUuid);

    List<PlayerWarp> getWarpsByCategory(WarpCategory category);

    Map<Integer, PlayerWarp> getActiveSponsors();

    /**
     * Teleports the player directly to a warp without going through chat command routing.
     * Respects locks, bans, whitelists, passwords, costs, and safe-location checks unless bypassed.
     */
    boolean teleportPlayer(Player player, PlayerWarp warp);

    boolean teleportPlayer(Player player, String warpName);

    /**
     * Finds the nearest accessible warp to a location (used by EvergreenShopFinder).
     * Prefers warps owned by {@code preferredOwner} when within {@code maxRadius} blocks.
     */
    Optional<PlayerWarp> findNearestWarp(Location loc, Player viewer, UUID preferredOwner, double maxRadius);
}
