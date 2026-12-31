package ever.green.warps.api.events;

import ever.green.warps.model.PlayerWarp;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired whenever a warp's metadata, location, lock, sponsor, or web-map visibility changes
 * so map addons (PrettyMap, Squaremap) can refresh markers immediately.
 */
public class EvergreenWarpUpdateEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final PlayerWarp warp;

    public EvergreenWarpUpdateEvent(PlayerWarp warp) {
        this.warp = warp;
    }

    public PlayerWarp getWarp() {
        return warp;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
