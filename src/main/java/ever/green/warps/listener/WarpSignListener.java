package ever.green.warps.listener;

import ever.green.warps.EvergreenWarpsPlugin;
import ever.green.warps.manager.WarpManager;
import ever.green.warps.model.PlayerWarp;
import ever.green.warps.util.TextUtil;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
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
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.Optional;

/**
 * Supports BOTH:
 * 1. Existing live Olzie PlayerWarps signs ("WARP TO" on line 2, "<warp>" on line 3)
 *    and creating signs with line 1 = "warp" / "[Warp]" / "[pw]" + line 2 = "<warp>".
 * 2. Works on standing, wall, and hanging signs (front & back sides).
 * 3. Updates warp owner display names on join.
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
        Player player = event.getPlayer();
        warps.updateOwnerNameIfOnline(player);
        warps.cachePlayerSkin(player);
        // Gentle sponsor expiry / recently-expired nudge 7s after join (sits neatly below MOTD)
        java.util.UUID uuid = player.getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!plugin.isEnabled()) return;
            Player online = Bukkit.getPlayer(uuid);
            if (online != null && online.isOnline()) {
                warps.sendSponsorLoginNudge(online);
            }
        }, 140L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        warps.handlePlayerQuit(event.getPlayer().getUniqueId());
        if (plugin.getDialogManager() != null) {
            plugin.getDialogManager().handlePlayerQuit(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        if (event.getEntity() instanceof Player player && warps.hasFallImmunity(player.getUniqueId())) {
            event.setCancelled(true);
            player.setFallDistance(0f);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        if (plugin.isSideBySideTestMode() || !plugin.getConfig().getBoolean("general.enable-signs", true)) {
            return;
        }
        String line0 = PlainTextComponentSerializer.plainText().serialize(event.line(0)).trim();
        if (!line0.equalsIgnoreCase("warp")
                && !line0.equalsIgnoreCase("[Warp]")
                && !line0.equalsIgnoreCase("[pw]")
                && !line0.equalsIgnoreCase("[PlayerWarp]")) {
            return;
        }
        String warpName = PlainTextComponentSerializer.plainText().serialize(event.line(1)).trim();
        Player player = event.getPlayer();
        if (!player.hasPermission("pw.warp.sign")
                && !player.hasPermission("pw.admin")
                && !player.hasPermission("pw.admin.*")) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cYou don't have permission to create warp signs."));
            return;
        }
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
        // Match Evergreen's clean live sign layout (blank, WARP TO, <warp>, blank)
        event.line(0, TextUtil.color(""));
        event.line(1, TextUtil.color("&fWARP TO"));
        event.line(2, TextUtil.color("&#48ab76" + warp.getName()));
        event.line(3, TextUtil.color(""));
        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Created warp sign for &#48ab76" + warp.getName() + "&f!"));
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onSignInteract(PlayerInteractEvent event) {
        if (plugin.isSideBySideTestMode() || !plugin.getConfig().getBoolean("general.enable-signs", true)) {
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getHand() != EquipmentSlot.HAND) return;
        Block block = event.getClickedBlock();
        if (block == null || !(block.getState() instanceof Sign sign)) return;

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
        if (event.getPlayer().isSneaking()) {
            if (plugin.getWarpCommand() != null) {
                plugin.getWarpCommand().sendWarpInfo(event.getPlayer(), opt.get());
            }
            return;
        }
        warps.teleportPlayer(event.getPlayer(), opt.get());
    }

    private static String extractWarpFromSide(SignSide side) {
        String l0 = PlainTextComponentSerializer.plainText().serialize(side.line(0)).trim();
        String l1 = PlainTextComponentSerializer.plainText().serialize(side.line(1)).trim();
        String l2 = PlainTextComponentSerializer.plainText().serialize(side.line(2)).trim();

        // Format A: Live Olzie / Evergreen sign ("", "WARP TO", "<warp>", "")
        if (l1.equalsIgnoreCase("WARP TO") && !l2.isEmpty()) {
            return l2;
        }
        // Format B: Classic "[Warp]" / "[pw]" on line 0, "<warp>" on line 1
        if ((l0.equalsIgnoreCase("[Warp]") || l0.equalsIgnoreCase("[pw]") || l0.equalsIgnoreCase("[PlayerWarp]")) && !l1.isEmpty()) {
            return l1;
        }
        return null;
    }
}
