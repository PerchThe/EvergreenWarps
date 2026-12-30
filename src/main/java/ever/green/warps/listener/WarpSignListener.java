package ever.green.warps.listener;

import ever.green.warps.EvergreenWarpsPlugin;
import ever.green.warps.manager.WarpManager;
import ever.green.warps.model.PlayerWarp;
import ever.green.warps.util.TextUtil;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.Optional;

/**
 * Supports [Warp] / [pw] signs on standing, wall, and hanging signs,
 * plus updates owner display names on join.
 */
public class WarpSignListener implements Listener {

    private final EvergreenWarpsPlugin plugin;
    private final WarpManager warps;

    public WarpSignListener(EvergreenWarpsPlugin plugin, WarpManager warps) {
        this.plugin = plugin;
        this.warps = warps;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        warps.updateOwnerNameIfOnline(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        String line0 = PlainTextComponentSerializer.plainText().serialize(event.line(0)).trim();
        if (!line0.equalsIgnoreCase("[Warp]") && !line0.equalsIgnoreCase("[pw]") && !line0.equalsIgnoreCase("[PlayerWarp]")) {
            return;
        }
        String warpName = PlainTextComponentSerializer.plainText().serialize(event.line(1)).trim();
        Player player = event.getPlayer();
        if (warpName.isEmpty()) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Put a warp name on line 2 of the sign."));
            return;
        }
        Optional<PlayerWarp> opt = warps.getWarp(warpName);
        if (opt.isEmpty()) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No warp named &#7db597" + warpName + " &fexists."));
            return;
        }
        PlayerWarp warp = opt.get();
        event.line(0, TextUtil.color("&8[&#48ab76Warp&8]"));
        event.line(1, TextUtil.color("&#7db597" + warp.getName()));
        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Created warp sign for &#48ab76" + warp.getName() + "&f!"));
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onSignInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        if (block == null || !(block.getState() instanceof Sign sign)) return;
        if (event.getPlayer().isSneaking()) return;

        // Check both front and back sides (works on standing, wall, and hanging signs)
        String warpName = extractWarpFromSide(sign.getSide(Side.FRONT));
        if (warpName == null) {
            warpName = extractWarpFromSide(sign.getSide(Side.BACK));
        }
        if (warpName == null) return;

        Optional<PlayerWarp> opt = warps.getWarp(warpName);
        if (opt.isEmpty()) {
            event.getPlayer().sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp &#7db597" + warpName + " &fno longer exists."));
            return;
        }
        event.setCancelled(true);
        warps.teleportPlayer(event.getPlayer(), opt.get());
    }

    private static String extractWarpFromSide(SignSide side) {
        String header = PlainTextComponentSerializer.plainText().serialize(side.line(0)).trim();
        if (!header.equalsIgnoreCase("[Warp]") && !header.equalsIgnoreCase("[pw]") && !header.equalsIgnoreCase("[PlayerWarp]")) {
            return null;
        }
        String target = PlainTextComponentSerializer.plainText().serialize(side.line(1)).trim();
        return target.isEmpty() ? null : target;
    }
}
