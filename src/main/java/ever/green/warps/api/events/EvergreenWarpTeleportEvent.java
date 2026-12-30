package ever.green.warps.api.events;

import ever.green.warps.model.PlayerWarp;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

public class EvergreenWarpTeleportEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;
    private final PlayerWarp warp;
    private boolean cancelled;

    public EvergreenWarpTeleportEvent(Player player, PlayerWarp warp) {
        this.player = player;
        this.warp = warp;
    }

    public Player getPlayer() {
        return player;
    }

    public PlayerWarp getWarp() {
        return warp;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
