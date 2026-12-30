package ever.green.warps.api.events;

import ever.green.warps.model.PlayerWarp;
import org.bukkit.command.CommandSender;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

public class EvergreenWarpRemoveEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final CommandSender remover;
    private final PlayerWarp warp;

    public EvergreenWarpRemoveEvent(CommandSender remover, PlayerWarp warp) {
        this.remover = remover;
        this.warp = warp;
    }

    public CommandSender getRemover() {
        return remover;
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
