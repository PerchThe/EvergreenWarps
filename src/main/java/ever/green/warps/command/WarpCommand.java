package ever.green.warps.command;

import ever.green.warps.EvergreenWarpsPlugin;
import ever.green.warps.gui.WarpGuiHolder;
import ever.green.warps.manager.WarpManager;
import ever.green.warps.migration.PlayerWarpsMigrator;
import ever.green.warps.model.PlayerWarp;
import ever.green.warps.model.WarpCategory;
import ever.green.warps.model.WarpSort;
import ever.green.warps.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Warp-aware command handler with 1:1 compatibility for Olzie PlayerWarps syntaxes
 * (/w open favourite, /pw open visitedwarps, /w open shops, /w reposition, /w setowner,
 * /w desc set|remove, /w icon set|remove, /w ban set|remove|list, /w near, category shortcuts, etc.)
 * while ensuring warps like `tags` and `help` never collide with subcommands.
 */
public class WarpCommand implements CommandExecutor, TabCompleter {

    private static final Set<String> HUB_SINGLE_COMMANDS = Set.of(
            "open", "menu", "hub", "top", "my", "mine", "mywarps", "fav", "favs", "favourite", "favourites",
            "favorite", "favorites", "history", "visited", "visitedwarps", "recent", "search",
            "rtp", "random", "near", "help", "?"
    );

    private static final List<String> SUBCOMMANDS = List.of(
            "open", "tp", "top", "player", "info", "list", "my", "fav", "history", "search", "rtp", "near",
            "set", "remove", "manage", "settings", "desc", "category", "icon",
            "reposition", "relocate", "rename", "lock", "password", "rate",
            "ban", "unban", "whitelist", "setowner", "transfer", "sponsor",
            "shops", "community", "minigames", "others", "admin"
    );

    private static final Set<String> RESERVED_VERBS = Set.of(
            "open", "menu", "hub", "tp", "visit", "go", "top", "player", "owner", "by", "info", "list", "all",
            "my", "mine", "mywarps", "fav", "favs", "favourite", "favourites", "favorite", "favorites",
            "history", "visited", "visitedwarps", "recent", "search", "find", "rtp", "random", "near",
            "set", "create", "remove", "delete", "del", "manage", "edit", "settings",
            "desc", "description", "category", "cat", "icon", "reposition", "relocate", "move", "reset",
            "rename", "lock", "unlock", "password", "pw", "cost", "fee", "rate",
            "ban", "unban", "whitelist", "setowner", "transfer", "sponsor",
            "shops", "community", "minigames", "others", "other", "admin", "help", "?"
    );

    private final EvergreenWarpsPlugin plugin;
    private final WarpManager warps;

    public WarpCommand(EvergreenWarpsPlugin plugin, WarpManager warps) {
        this.plugin = plugin;
        this.warps = warps;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (command.getName().equalsIgnoreCase("categorizewarp")
                || command.getName().equalsIgnoreCase("twcategorize")) {
            return handleCategorizeCommand(sender, args);
        }

        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Loaded &#48ab76" + warps.getAllWarps().size() + " &fwarps. Use &#7db597/" + plugin.getBaseCommand() + " admin migrate-playerwarps confirm&f."));
                return true;
            }
            if (!player.hasPermission("pw.open") && !player.hasPermission("pw.use")
                    && !player.hasPermission("pw.admin") && !player.hasPermission("pw.admin.*")) {
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cYou don't have permission to open Player Warps."));
                return true;
            }
            plugin.getGuiManager().openHub(player);
            return true;
        }

        String first = args[0];
        String lower = first.toLowerCase(Locale.ROOT);

        // Admin subcommands & legacy console-run admin commands (e.g. MyCommand resourcereset.yml)
        if (lower.equals("admin") || lower.equals("removeall") || lower.equals("transferall")
                || lower.equals("reload") || lower.equals("dbexec")) {
            if (!lower.equals("admin")) {
                String[] shifted = new String[args.length + 1];
                shifted[0] = "admin";
                System.arraycopy(args, 0, shifted, 1, args.length);
                return handleAdmin(sender, shifted);
            }
            return handleAdmin(sender, args);
        }

        // Console or player `/pw open <menu> [-player <viewer>] [-view <owner>]` (1:1 MyCommand /warps support)
        if (lower.equals("open") || lower.equals("menu") || lower.equals("hub")) {
            return handleOpenCommand(sender, args);
        }

        // Console / admin `/w <warp> <onlinePlayer>` teleport support (never intercepts subcommand verbs!)
        if (args.length == 2 && !RESERVED_VERBS.contains(lower)
                && (sender.hasPermission("pw.admin") || sender.hasPermission("pw.admin.*"))) {
            Optional<PlayerWarp> maybeWarp = warps.getWarp(first);
            Player targetPlayer = Bukkit.getPlayerExact(args[1]);
            if (maybeWarp.isPresent() && targetPlayer != null) {
                warps.teleportPlayer(targetPlayer, maybeWarp.get());
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Teleported &#7db597" + targetPlayer.getName()
                        + " &fto &#48ab76" + maybeWarp.get().getName() + "&f."));
                return true;
            }
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Only players can use this subcommand."));
            return true;
        }

        // Warp-aware single-arg routing: existing warps (like `tags` or `help`) always teleport directly!
        if (args.length == 1 && !HUB_SINGLE_COMMANDS.contains(lower)) {
            Optional<PlayerWarp> direct = warps.getWarp(first);
            if (direct.isPresent()) {
                warps.teleportPlayer(player, direct.get());
                return true;
            }
        }

        switch (lower) {
            case "shops", "community", "minigames", "others", "other" -> {
                WarpCategory cat = WarpCategory.fromString(lower);
                plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.CATEGORY, cat, warps.getPlayerSort(player.getUniqueId()), null, 0);
                return true;
            }
            case "top" -> {
                WarpSort sort = WarpSort.MONTHLY_VISITS;
                if (args.length >= 2) {
                    sort = switch (args[1].toLowerCase(Locale.ROOT)) {
                        case "visits", "total", "all" -> WarpSort.VISITS;
                        case "rating", "rated", "stars" -> WarpSort.RATING;
                        case "fav", "favs", "favourites", "favorites" -> WarpSort.FAVOURITES;
                        case "newest", "new" -> WarpSort.NEWEST;
                        default -> WarpSort.MONTHLY_VISITS;
                    };
                }
                plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.ALL, null, sort, null, 0);
                return true;
            }
            case "player", "owner", "by" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/" + plugin.getBaseCommand() + " player <username>"));
                    return true;
                }
                Optional<UUID> ownerUuid = warps.resolveOwnerUuidByName(args[1]);
                if (ownerUuid.isEmpty()) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No player named &#7db597" + args[1] + " &fwas found."));
                    return true;
                }
                String display = warps.resolveOwnerDisplayName(ownerUuid.get(), args[1]);
                plugin.getGuiManager().openPlayerWarps(player, ownerUuid.get(), display, warps.getPlayerSort(player.getUniqueId()), 0);
                return true;
            }
            case "info" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w info <warp>"));
                    return true;
                }
                Optional<PlayerWarp> target = warps.getWarp(args[1]);
                if (target.isEmpty()) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No warp named &#7db597" + args[1] + " &fwas found."));
                    return true;
                }
                sendWarpInfo(player, target.get());
                return true;
            }
            case "tp", "visit", "go" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w tp <warp> [password]"));
                    return true;
                }
                Optional<PlayerWarp> target = warps.getWarp(args[1]);
                if (target.isEmpty()) {
                    target = warps.findBestFuzzyWarp(player, args[1]);
                    if (target.isPresent()) {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Closest match: &#48ab76" + target.get().getName() + "&f."));
                    }
                }
                if (target.isEmpty()) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No warp named &#7db597" + args[1] + " &fwas found."));
                    return true;
                }
                warps.teleportPlayer(player, target.get(), args.length >= 3 ? args[2] : null);
                return true;
            }
            case "list", "all" -> {
                if (args.length >= 2) {
                    String catArg = args[1].toLowerCase(Locale.ROOT);
                    if (catArg.equals("all")) {
                        plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.ALL, null, warps.getPlayerSort(player.getUniqueId()), null, 0);
                    } else {
                        WarpCategory cat = WarpCategory.fromString(catArg);
                        plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.CATEGORY, cat, warps.getPlayerSort(player.getUniqueId()), null, 0);
                    }
                } else {
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.ALL, null, warps.getPlayerSort(player.getUniqueId()), null, 0);
                }
                return true;
            }
            case "my", "mine", "mywarps" -> {
                plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.MY_WARPS, null, warps.getPlayerSort(player.getUniqueId()), null, 0);
                return true;
            }
            case "fav", "favs", "favourite", "favourites", "favorite", "favorites" -> {
                if (args.length >= 2) {
                    Optional<PlayerWarp> target = warps.getWarp(args[1]);
                    if (target.isEmpty()) {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No warp named &#7db597" + args[1] + " &fwas found."));
                        return true;
                    }
                    boolean added = warps.toggleFavourite(player, target.get());
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + (added
                            ? "Added &#48ab76" + target.get().getName() + " &fto your favourites!"
                            : "Removed &#48ab76" + target.get().getName() + " &ffrom your favourites.")));
                } else {
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.FAVOURITES, null, warps.getPlayerSort(player.getUniqueId()), null, 0);
                }
                return true;
            }
            case "history", "visited", "visitedwarps", "recent" -> {
                plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.HISTORY, null, warps.getPlayerSort(player.getUniqueId()), null, 0);
                return true;
            }
            case "search", "find" -> {
                if (args.length >= 2) {
                    String q = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.SEARCH, null, warps.getPlayerSort(player.getUniqueId()), q, 0);
                } else {
                    plugin.getDialogManager().openSearchDialog(player, null);
                }
                return true;
            }
            case "rtp", "random" -> {
                plugin.getGuiManager().teleportRandomWarp(player);
                return true;
            }
            case "near" -> {
                double radius = plugin.getConfig().getDouble("general.near-default-radius", 100.0);
                if (args.length >= 2) {
                    try {
                        radius = Math.max(10.0, Math.min(1000.0, Double.parseDouble(args[1])));
                    } catch (NumberFormatException ignored) {}
                }
                List<Map.Entry<PlayerWarp, Double>> nearby = warps.findNearbyWarps(player.getLocation(), player, radius);
                if (nearby.isEmpty()) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No player warps found within &#7db597" + (int) radius + " blocks&f."));
                    return true;
                }
                player.sendMessage(TextUtil.color("&8• &#48ab76Nearby Warps &8(&f" + nearby.size() + " within " + (int) radius + "m&8) •"));
                int shown = 0;
                for (Map.Entry<PlayerWarp, Double> e : nearby) {
                    if (shown++ >= 12) break;
                    PlayerWarp w = e.getKey();
                    int dist = (int) Math.round(e.getValue());
                    Component line = TextUtil.color("&#48ab76" + w.getName() + " &7(" + dist + "m) &8— &f" + w.getOwnerName())
                            .hoverEvent(HoverEvent.showText(TextUtil.color("&#7db597Click here &fto teleport to &#48ab76" + w.getName())))
                            .clickEvent(ClickEvent.runCommand("/" + plugin.getBaseCommand() + " tp " + w.getName()));
                    player.sendMessage(line);
                }
                return true;
            }
            case "set", "create" -> {
                if (!player.hasPermission("pw.set") && !player.hasPermission("pw.admin") && !player.hasPermission("pw.admin.*")) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cYou don't have permission to create warps."));
                    return true;
                }
                if (args.length < 2) {
                    plugin.getDialogManager().openCreateWarpDialog(player, null);
                    return true;
                }
                WarpManager.ActionResult r = warps.createWarp(player, args[1]);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                if (r.ok() && r.warp() != null && plugin.getConfig().getBoolean("general.auto-open-category-on-create", true)) {
                    plugin.getDialogManager().openCategoryPicker(player, r.warp(), false);
                }
                return true;
            }
            case "remove", "delete", "del" -> {
                if (!player.hasPermission("pw.remove") && !player.hasPermission("pw.admin") && !player.hasPermission("pw.admin.*")) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cYou don't have permission to remove warps."));
                    return true;
                }
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w remove <warp>"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                target.ifPresent(w -> plugin.getDialogManager().openDeleteConfirm(player, w));
                return true;
            }
            case "manage", "edit", "settings" -> {
                if (args.length < 2) {
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.MY_WARPS, null, warps.getPlayerSort(player.getUniqueId()), null, 0);
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                target.ifPresent(w -> plugin.getDialogManager().openManageWarp(player, w));
                return true;
            }
            case "desc", "description" -> {
                // Supports BOTH `/w desc <warp> [text]` AND legacy `/pw desc set|remove <warp> [text]`
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w desc <warp> [description]"));
                    return true;
                }
                if (args[1].equalsIgnoreCase("remove") || args[1].equalsIgnoreCase("clear")) {
                    if (args.length < 3) {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w desc remove <warp>"));
                        return true;
                    }
                    requireManagedWarp(player, args[2]).ifPresent(w -> {
                        warps.setDescription(w, null);
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Cleared description for &#48ab76" + w.getName() + "&f."));
                    });
                    return true;
                }
                int offset = args[1].equalsIgnoreCase("set") ? 2 : 1;
                if (args.length <= offset) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w desc <warp> [description]"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[offset]);
                if (target.isEmpty()) return true;
                if (args.length == offset + 1) {
                    plugin.getDialogManager().openDescriptionDialog(player, target.get(), target.get().getDescription(), null);
                } else {
                    String text = String.join(" ", Arrays.copyOfRange(args, offset + 1, args.length));
                    WarpManager.ActionResult r = warps.updateDescription(target.get(), text.equalsIgnoreCase("clear") ? null : text);
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                }
                return true;
            }
            case "category", "cat" -> {
                int offset = (args.length >= 2 && args[1].equalsIgnoreCase("set")) ? 2 : 1;
                if (args.length <= offset) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w category <warp> [shops|community|minigames|others]"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[offset]);
                if (target.isEmpty()) return true;
                if (args.length <= offset + 1) {
                    plugin.getDialogManager().openCategoryPicker(player, target.get(), false);
                } else {
                    WarpCategory cat = WarpCategory.fromString(args[offset + 1]);
                    warps.setCategory(target.get(), cat);
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Set &#48ab76" + target.get().getName()
                            + "&f's category to &#7db597" + cat.getDisplayName() + "&f!"));
                }
                return true;
            }
            case "icon" -> {
                // Supports BOTH `/w icon <warp> [reset]` AND legacy `/pw icon set|remove <warp>`
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w icon <warp> [reset]"));
                    return true;
                }
                if (args[1].equalsIgnoreCase("remove") || args[1].equalsIgnoreCase("reset")) {
                    if (args.length < 3) {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w icon remove <warp>"));
                        return true;
                    }
                    requireManagedWarp(player, args[2]).ifPresent(w -> {
                        warps.resetIcon(w);
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Reset icon for &#48ab76" + w.getName() + "&f."));
                    });
                    return true;
                }
                int offset = args[1].equalsIgnoreCase("set") ? 2 : 1;
                if (args.length <= offset) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w icon <warp> [reset]"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[offset]);
                if (target.isEmpty()) return true;
                if (args.length > offset + 1 && (args[offset + 1].equalsIgnoreCase("reset") || args[offset + 1].equalsIgnoreCase("remove"))) {
                    warps.resetIcon(target.get());
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Reset icon for &#48ab76" + target.get().getName() + "&f."));
                } else {
                    WarpManager.ActionResult r = warps.setIconFromItem(target.get(), player.getInventory().getItemInMainHand());
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                }
                return true;
            }
            case "reposition", "relocate", "move", "reset" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w reposition <warp>"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                WarpManager.ActionResult r = warps.relocateWarp(player, target.get());
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                return true;
            }
            case "rename" -> {
                if (args.length < 3) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w rename <warp> <newName>"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                WarpManager.ActionResult r = warps.renameWarp(player, target.get(), args[2]);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                return true;
            }
            case "lock", "unlock" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w lock <warp>"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                boolean newLock;
                if (args.length >= 3 && (args[2].equalsIgnoreCase("true") || args[2].equalsIgnoreCase("false"))) {
                    newLock = Boolean.parseBoolean(args[2]);
                } else {
                    newLock = lower.equals("lock") && !target.get().isLocked();
                }
                warps.setLocked(target.get(), newLock);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp &#48ab76" + target.get().getName()
                        + " &fis now " + (newLock ? "&clocked" : "&#48ab76unlocked") + "&f."));
                return true;
            }
            case "password", "pw" -> {
                // Supports `/w password <warp> [pw|clear]` AND legacy `/pw password set|remove <warp> [pw]`
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w password <warp> [password|clear]"));
                    return true;
                }
                if (args[1].equalsIgnoreCase("remove") || args[1].equalsIgnoreCase("clear")) {
                    if (args.length < 3) {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w password remove <warp>"));
                        return true;
                    }
                    requireManagedWarp(player, args[2]).ifPresent(w -> {
                        warps.setPassword(w, null);
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Removed password from &#48ab76" + w.getName() + "&f."));
                    });
                    return true;
                }
                int offset = args[1].equalsIgnoreCase("set") ? 2 : 1;
                if (args.length <= offset) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w password <warp> [password|clear]"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[offset]);
                if (target.isEmpty()) return true;
                if (args.length == offset + 1) {
                    plugin.getDialogManager().openSetPasswordDialog(player, target.get(), null);
                } else {
                    String val = args[offset + 1].equalsIgnoreCase("clear") || args[offset + 1].equalsIgnoreCase("remove") ? null : args[offset + 1];
                    warps.setPassword(target.get(), val);
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + (val == null
                            ? "Removed password from &#48ab76" + target.get().getName() + "&f."
                            : "Updated password for &#48ab76" + target.get().getName() + "&f.")));
                }
                return true;
            }
            case "cost", "fee" -> {
                if (!plugin.getConfig().getBoolean("general.allow-warp-cost", false) && !player.hasPermission("pw.admin")) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp entry fees are disabled on Evergreen."));
                    return true;
                }
                if (args.length < 3) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w cost <warp> <amount>"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                try {
                    double amt = Double.parseDouble(args[2]);
                    warps.setCost(target.get(), Math.max(0.0, amt));
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Set entry fee for &#48ab76" + target.get().getName()
                            + " &fto &#7db597" + (amt > 0 ? plugin.getHooks().formatMoney(amt) : "Free") + "&f."));
                } catch (NumberFormatException e) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cInvalid amount."));
                }
                return true;
            }
            case "rate" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w rate <warp> [1-5]"));
                    return true;
                }
                Optional<PlayerWarp> target = warps.getWarp(args[1]);
                if (target.isEmpty()) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No warp named &#7db597" + args[1] + " &fwas found."));
                    return true;
                }
                if (args.length == 2) {
                    plugin.getDialogManager().openRateWarp(player, target.get());
                } else {
                    try {
                        int stars = Integer.parseInt(args[2]);
                        if (stars == 0) {
                            WarpManager.ActionResult r = warps.removeRating(player, target.get());
                            player.sendMessage(TextUtil.color(TextUtil.PREFIX + r.message()));
                        } else {
                            WarpManager.ActionResult r = warps.rateWarp(player, target.get(), stars);
                            player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                        }
                    } catch (NumberFormatException e) {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cEnter a rating from 1 to 5 (or 0 to remove)."));
                    }
                }
                return true;
            }
            case "ban" -> {
                if (!player.hasPermission("pw.ban") && !player.hasPermission("pw.admin") && !player.hasPermission("pw.admin.*")) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cYou don't have permission to ban players from warps."));
                    return true;
                }
                // Supports BOTH `/w ban <warp> <player>` AND legacy `/pw ban set|remove|list <warp> [player]`
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w ban <warp> <player> &8| &#7db597/w ban list <warp>"));
                    return true;
                }
                String mode = args[1].toLowerCase(Locale.ROOT);
                if (mode.equals("list") && args.length >= 3) {
                    requireManagedWarp(player, args[2]).ifPresent(w -> {
                        if (w.getBanned().isEmpty()) {
                            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No players are banned from &#48ab76" + w.getName() + "&f."));
                        } else {
                            List<String> names = new ArrayList<>();
                            for (UUID u : w.getBanned()) {
                                names.add(warps.resolveOwnerDisplayName(u, null));
                            }
                            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Banned from &#48ab76" + w.getName() + "&f: &#7db597" + String.join("&f, &#7db597", names)));
                        }
                    });
                    return true;
                }
                if (mode.equals("remove") && args.length >= 4) {
                    requireManagedWarp(player, args[2]).ifPresent(w -> {
                        OfflinePlayer op = warps.resolveCachedPlayer(args[3]).orElse(null);
                        if (op == null) {
                            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cPlayer &#7db597" + args[3] + " &cwas not found."));
                            return;
                        }
                        WarpManager.ActionResult r = warps.unbanPlayer(w, op);
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                    });
                    return true;
                }
                int offset = mode.equals("set") ? 2 : 1;
                if (args.length <= offset + 1) {
                    Optional<PlayerWarp> w = args.length > offset ? requireManagedWarp(player, args[offset]) : Optional.empty();
                    w.ifPresent(warp -> plugin.getDialogManager().openBansDialog(player, warp, null));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[offset]);
                if (target.isEmpty()) return true;
                OfflinePlayer op = warps.resolveCachedPlayer(args[offset + 1]).orElse(null);
                if (op == null) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cPlayer &#7db597" + args[offset + 1] + " &cwas not found."));
                    return true;
                }
                String reason = args.length > offset + 2 ? String.join(" ", Arrays.copyOfRange(args, offset + 2, args.length)) : null;
                WarpManager.ActionResult r = warps.banPlayer(target.get(), op, reason);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                return true;
            }
            case "unban" -> {
                if (args.length < 3) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w unban <warp> <player>"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                OfflinePlayer op = warps.resolveCachedPlayer(args[2]).orElse(null);
                if (op == null) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cPlayer &#7db597" + args[2] + " &cwas not found."));
                    return true;
                }
                WarpManager.ActionResult r = warps.unbanPlayer(target.get(), op);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                return true;
            }
            case "whitelist" -> {
                // Supports BOTH `/w whitelist <warp> [toggle|add|remove] [player]` AND legacy `/pw whitelist set|remove|list|toggle <warp> [player]`
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w whitelist <warp> [toggle|add|remove] [player]"));
                    return true;
                }
                String a1 = args[1].toLowerCase(Locale.ROOT);
                if ((a1.equals("set") || a1.equals("add") || a1.equals("remove") || a1.equals("toggle") || a1.equals("list")) && args.length >= 3) {
                    Optional<PlayerWarp> target = requireManagedWarp(player, args[2]);
                    if (target.isEmpty()) return true;
                    handleWhitelistAction(player, target.get(), a1, args.length >= 4 ? args[3] : null);
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                if (args.length == 2) {
                    plugin.getDialogManager().openWhitelistDialog(player, target.get(), null);
                } else {
                    handleWhitelistAction(player, target.get(), args[2].toLowerCase(Locale.ROOT), args.length >= 4 ? args[3] : null);
                }
                return true;
            }
            case "setowner", "transfer" -> {
                if (args.length < 3) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w setowner <warp> <player>"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                OfflinePlayer newOwner = warps.resolveCachedPlayer(args[2]).orElse(null);
                if (newOwner == null) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cPlayer &#7db597" + args[2] + " &cwas not found."));
                    return true;
                }
                WarpManager.ActionResult r = warps.transferWarp(player, target.get(), newOwner);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                return true;
            }
            case "sponsor" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/" + plugin.getBaseCommand() + " sponsor <warp> [slot|remove] &8| &#7db597/" + plugin.getBaseCommand() + " sponsor remove <warp>"));
                    return true;
                }
                if (args[1].equalsIgnoreCase("remove") || args[1].equalsIgnoreCase("cancel")) {
                    if (args.length < 3) {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/" + plugin.getBaseCommand() + " sponsor remove <warp>"));
                        return true;
                    }
                    Optional<PlayerWarp> target = requireManagedWarp(player, args[2]);
                    if (target.isEmpty()) return true;
                    WarpManager.ActionResult r = warps.removeSponsorNoRefund(player, target.get());
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                if (args.length == 2) {
                    plugin.getDialogManager().openSponsorSlotsForWarp(player, target.get(), null);
                } else if (args[2].equalsIgnoreCase("remove") || args[2].equalsIgnoreCase("cancel")) {
                    WarpManager.ActionResult r = warps.removeSponsorNoRefund(player, target.get());
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                } else {
                    try {
                        int slot = Integer.parseInt(args[2]);
                        WarpManager.ActionResult r = warps.purchaseSponsor(player, target.get(), slot, null);
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                    } catch (NumberFormatException e) {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cInvalid slot number."));
                    }
                }
                return true;
            }
            case "help", "?" -> {
                sendHelp(player);
                return true;
            }
            default -> {
                Optional<PlayerWarp> direct = warps.getWarp(first);
                if (direct.isPresent()) {
                    warps.teleportPlayer(player, direct.get(), args.length >= 2 ? args[1] : null);
                } else {
                    Optional<PlayerWarp> fuzzy = warps.findBestFuzzyWarp(player, first);
                    if (fuzzy.isPresent()) {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Closest match: &#48ab76" + fuzzy.get().getName() + "&f."));
                        warps.teleportPlayer(player, fuzzy.get(), args.length >= 2 ? args[1] : null);
                    } else {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No warp named &#7db597" + first + " &fwas found. Try &#48ab76/w search " + first + "&f."));
                    }
                }
                return true;
            }
        }
    }

    private boolean handleOpenCommand(CommandSender sender, String[] args) {
        String menu = args.length >= 2 && !args[1].startsWith("-") ? args[1] : null;
        String targetPlayerName = null;
        String viewOwnerName = null;

        for (int i = 1; i < args.length; i++) {
            String tok = args[i];
            if (tok.equalsIgnoreCase("-player") && i + 1 < args.length) {
                targetPlayerName = args[++i];
            } else if (tok.equalsIgnoreCase("-view") && i + 1 < args.length) {
                viewOwnerName = args[++i];
            }
        }

        Player viewer;
        if (targetPlayerName != null) {
            if (sender instanceof Player p && !p.getName().equalsIgnoreCase(targetPlayerName)
                    && !sender.hasPermission("pw.admin") && !sender.hasPermission("pw.admin.*")) {
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cYou don't have permission to open menus for other players."));
                return true;
            }
            viewer = Bukkit.getPlayerExact(targetPlayerName);
            if (viewer == null) {
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Player &#7db597" + targetPlayerName + " &fis not online."));
                return true;
            }
        } else if (sender instanceof Player p) {
            viewer = p;
        } else {
            sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Specify -player <name> when running from console."));
            return true;
        }

        if (viewOwnerName != null && !viewOwnerName.isBlank()) {
            Optional<UUID> ownerUuid = warps.resolveOwnerUuidByName(viewOwnerName);
            if (ownerUuid.isEmpty()) {
                viewer.sendMessage(TextUtil.color(TextUtil.PREFIX + "No player named &#7db597" + viewOwnerName + " &fwas found."));
                return true;
            }
            String display = warps.resolveOwnerDisplayName(ownerUuid.get(), viewOwnerName);
            plugin.getGuiManager().openPlayerWarps(viewer, ownerUuid.get(), display, warps.getPlayerSort(viewer.getUniqueId()), 0);
            return true;
        }

        handleOpenMenu(viewer, menu);
        return true;
    }

    private void handleOpenMenu(Player player, String target) {
        if (target == null || target.isBlank() || target.equalsIgnoreCase("category") || target.equalsIgnoreCase("main") || target.equalsIgnoreCase("hub")) {
            plugin.getGuiManager().openHub(player);
            return;
        }
        String t = target.toLowerCase(Locale.ROOT);
        WarpSort savedSort = warps.getPlayerSort(player.getUniqueId());
        switch (t) {
            case "all", "playerwarp", "warps" ->
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.ALL, null, savedSort, null, 0);
            case "mywarps", "my", "mine" ->
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.MY_WARPS, null, savedSort, null, 0);
            case "favourite", "favourites", "favorite", "favorites", "fav" ->
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.FAVOURITES, null, savedSort, null, 0);
            case "visitedwarps", "visited", "history", "recent" ->
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.HISTORY, null, savedSort, null, 0);
            case "shops", "community", "minigames", "others", "other" ->
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.CATEGORY, WarpCategory.fromString(t), savedSort, null, 0);
            default -> plugin.getGuiManager().openHub(player);
        }
    }

    private void handleWhitelistAction(Player player, PlayerWarp warp, String action, String targetPlayer) {
        switch (action) {
            case "toggle" -> {
                warps.setWhitelistEnabled(warp, !warp.isWhitelistEnabled());
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Whitelist mode for &#48ab76" + warp.getName()
                        + " &fis now " + (warp.isWhitelistEnabled() ? "&#48ab76ON" : "&7OFF") + "&f."));
            }
            case "list" -> {
                if (warp.getWhitelisted().isEmpty()) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No players are whitelisted on &#48ab76" + warp.getName() + "&f."));
                } else {
                    List<String> names = new ArrayList<>();
                    for (UUID u : warp.getWhitelisted()) {
                        OfflinePlayer op = Bukkit.getOfflinePlayer(u);
                        names.add(op.getName() != null ? op.getName() : u.toString().substring(0, 8));
                    }
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Whitelisted on &#48ab76" + warp.getName() + "&f: &#7db597" + String.join("&f, &#7db597", names)));
                }
            }
            case "add", "set" -> {
                if (targetPlayer == null) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w whitelist add <warp> <player>"));
                    return;
                }
                OfflinePlayer op = warps.resolveCachedPlayer(targetPlayer).orElse(null);
                if (op == null) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cPlayer &#7db597" + targetPlayer + " &cwas not found."));
                    return;
                }
                WarpManager.ActionResult r = warps.addWhitelist(warp, op);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + r.message()));
            }
            case "remove" -> {
                if (targetPlayer == null) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w whitelist remove <warp> <player>"));
                    return;
                }
                OfflinePlayer op = warps.resolveCachedPlayer(targetPlayer).orElse(null);
                if (op == null) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cPlayer &#7db597" + targetPlayer + " &cwas not found."));
                    return;
                }
                WarpManager.ActionResult r = warps.removeWhitelist(warp, op);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + r.message()));
            }
            default -> plugin.getDialogManager().openWhitelistDialog(player, warp, null);
        }
    }

    private boolean handleCategorizeCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Only players can use /categorizewarp."));
            return true;
        }
        if (args.length < 1) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/categorizewarp <warp>"));
            return true;
        }
        Optional<PlayerWarp> target = requireManagedWarp(player, args[0]);
        target.ifPresent(w -> plugin.getDialogManager().openCategoryPicker(player, w, false));
        return true;
    }

    private boolean handleAdmin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("pw.admin") && !sender.hasPermission("pw.admin.*")) {
            sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cYou don't have permission to use admin warp commands."));
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Admin: &#7db597reload&f, &#7db597audit [days]&f, &#7db597delete <warp>&f, &#7db597purge-world <world>&f, &#7db597removeall <player>&f, &#7db597transferall <old> <new>&f, &#7db597remove-sponsor <warp>&f, &#7db597purge-monthly&f, &#7db597refresh-spotlight&f, &#7db597migrate-playerwarps confirm"));
            return true;
        }
        String sub = args[1].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "audit" -> {
                int days = 180;
                if (args.length >= 3) {
                    try { days = Integer.parseInt(args[2]); } catch (NumberFormatException ignored) {}
                }
                warps.runAdminAudit(sender, days);
            }
            case "purge-world" -> {
                if (args.length < 3) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w admin purge-world <world>"));
                    return true;
                }
                int removed = warps.purgeWorld(sender, args[2]);
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Purged &#48ab76" + removed + " &fwarps in world &#7db597" + args[2] + "&f."));
            }
            case "dbexec" -> {
                // Safe 1:1 compatibility shim for legacy resource-reset scripts:
                // `pw dbexec delete from playerwarps_warps where world = "resource"`
                String rest = String.join(" ", Arrays.copyOfRange(args, 2, args.length)).trim();
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("(?i)^delete\\s+from\\s+\\w+\\s+where\\s+world\\s*=\\s*[\"']?([A-Za-z0-9_\\-]+)[\"']?;?$")
                        .matcher(rest);
                if (m.matches()) {
                    String world = m.group(1);
                    int removed = warps.purgeWorld(sender, world);
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Purged &#48ab76" + removed + " &fwarps in world &#7db597" + world + "&f."));
                } else {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cUnsupported dbexec statement. Use &#7db597/w admin purge-world <world>&c."));
                }
            }
            case "reload" -> {
                plugin.reloadConfig();
                try {
                    warps.reloadFromDatabase();
                    warps.scheduleMapRefresh();
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Reloaded config and &#48ab76" + warps.getAllWarps().size() + " &fwarps!"));
                } catch (Exception e) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cReload failed: " + e.getMessage()));
                }
            }
            case "delete" -> {
                if (args.length < 3) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w admin delete <warp>"));
                    return true;
                }
                Optional<PlayerWarp> w = warps.getWarp(args[2]);
                if (w.isEmpty()) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp not found."));
                    return true;
                }
                WarpManager.ActionResult r = warps.deleteWarp(sender, w.get());
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + r.message()));
            }
            case "removeall" -> {
                if (args.length < 3) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w admin removeall <player>"));
                    return true;
                }
                OfflinePlayer target = warps.resolveCachedPlayer(args[2]).orElse(null);
                if (target == null) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cPlayer &#7db597" + args[2] + " &cwas not found."));
                    return true;
                }
                int removed = warps.removeAllByOwner(sender, target);
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Removed &#48ab76" + removed + " &fwarps owned by &#7db597" + args[2] + "&f."));
            }
            case "transferall" -> {
                if (args.length < 4) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w admin transferall <oldOwner> <newOwner>"));
                    return true;
                }
                OfflinePlayer oldOwner = warps.resolveCachedPlayer(args[2]).orElse(null);
                OfflinePlayer newOwner = warps.resolveCachedPlayer(args[3]).orElse(null);
                if (oldOwner == null || newOwner == null) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cCould not resolve player(s): &#7db597" + args[2] + " &c/ &#7db597" + args[3]));
                    return true;
                }
                int moved = warps.transferAllByOwner(sender, oldOwner, newOwner);
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Transferred &#48ab76" + moved + " &fwarps from &#7db597" + args[2] + " &fto &#7db597" + args[3] + "&f."));
            }
            case "remove-sponsor", "unsponsor", "removesponsor" -> {
                if (args.length < 3) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/" + plugin.getBaseCommand() + " admin remove-sponsor <warp>"));
                    return true;
                }
                Optional<PlayerWarp> w = warps.getWarp(args[2]);
                if (w.isEmpty()) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp not found."));
                    return true;
                }
                WarpManager.ActionResult r = warps.removeSponsorNoRefund(sender, w.get());
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
            }
            case "purge-monthly" -> {
                warps.purgeMonthlyVisitsNow();
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Reset monthly visits for all &#48ab76" + warps.getAllWarps().size() + " &fwarps."));
            }
            case "refresh-spotlight" -> {
                warps.refreshDailySpotlight(true);
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Refreshed the 7 daily spotlight warps!"));
            }
            case "migrate-playerwarps" -> {
                if (args.length < 3 || !args[2].equalsIgnoreCase("confirm")) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "This imports &#7db597plugins/PlayerWarps/data/database.db &f(read-only) into EvergreenWarps. Run &#48ab76/w admin migrate-playerwarps confirm &fto proceed."));
                    return true;
                }
                File srcDb = new File(plugin.getDataFolder().getParentFile(), "PlayerWarps/data/database.db");
                if (!srcDb.exists()) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cCould not find " + srcDb.getPath()));
                    return true;
                }
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Starting read-only migration from PlayerWarps..."));
                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                    try {
                        PlayerWarpsMigrator.MigrationReport r = PlayerWarpsMigrator.migrate(srcDb, plugin.getDatabase(), true);
                        warps.reloadFromDatabase();
                        warps.scheduleMapRefresh();
                        if (!plugin.isEnabled()) return;
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "&#48ab76Migration complete in " + r.elapsedMs() + "ms!"));
                            sender.sendMessage(TextUtil.color("&7• Warps: &f" + r.warpsMigrated()
                                    + " &8| &7Icons: &f" + r.customIconsDecoded()
                                    + " &8| &7Sponsors: &f" + r.activeSponsorsMigrated()
                                    + " &8| &7Passwords: &f" + r.passwordsMigrated()));
                            sender.sendMessage(TextUtil.color("&7• Ratings: &f" + r.ratingsMigrated()
                                    + " &8| &7Favourites: &f" + r.favouritesMigrated()
                                    + " &8| &7Bans: &f" + r.bansMigrated()
                                    + " &8| &7Whitelists: &f" + r.whitelistsMigrated()));
                        });
                    } catch (Exception e) {
                        if (!plugin.isEnabled()) return;
                        Bukkit.getScheduler().runTask(plugin, () ->
                                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cMigration failed: " + e.getMessage())));
                    }
                });
            }
            default -> sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Unknown admin subcommand."));
        }
        return true;
    }

    private Optional<PlayerWarp> requireManagedWarp(Player player, String name) {
        Optional<PlayerWarp> opt = warps.getWarp(name);
        if (opt.isEmpty()) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No warp named &#7db597" + name + " &fwas found."));
            return Optional.empty();
        }
        if (!warps.canManage(player, opt.get())) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "You don't own &#7db597" + opt.get().getName() + "&f."));
            return Optional.empty();
        }
        return opt;
    }

    public void sendWarpInfo(Player player, PlayerWarp w) {
        player.sendMessage(TextUtil.color("&8• &#48ab76" + w.getName() + " &8• &7by &f" + w.getOwnerName()));
        String rating = w.getRatingCount() > 0
                ? String.format(Locale.US, "&e%.1f★ &7(%d)", w.getAverageRating(), w.getRatingCount())
                : "&7No ratings";
        player.sendMessage(TextUtil.color("&7Category: &#7db597" + w.getCategory().getDisplayName()
                + " &8| &7Monthly: &#7db597" + String.format(Locale.US, "%,d", w.getMonthlyVisits())
                + " &8| &7Total: &f" + String.format(Locale.US, "%,d", w.getVisits())
                + " &8| &7Favourites: &f" + String.format(Locale.US, "%,d", w.getFavouriteCount())
                + " &8| &7Rating: " + rating));

        String coords = String.format(Locale.US, "%d %d %d",
                (int) Math.floor(w.getX()), (int) Math.floor(w.getY()), (int) Math.floor(w.getZ()));
        Component locLine = TextUtil.color("&7Location: &f" + TextUtil.prettyWorld(w.getWorld()) + " &7(" + coords + ")")
                .hoverEvent(HoverEvent.showText(TextUtil.color("&#7db597Click here &fto copy coordinates!")))
                .clickEvent(ClickEvent.copyToClipboard(coords));
        player.sendMessage(locLine);

        if (w.getDescription() != null && !w.getDescription().isBlank()) {
            player.sendMessage(TextUtil.colorWithSprites("&7Description: &f" + w.getDescription()));
        }

        String base = "/" + plugin.getBaseCommand();
        Component actions = TextUtil.color("&#48ab76[Teleport]")
                .hoverEvent(HoverEvent.showText(TextUtil.color("&#7db597Click here &fto teleport to &#48ab76" + w.getName())))
                .clickEvent(ClickEvent.runCommand(base + " tp " + w.getName()))
                .append(TextUtil.color("  "))
                .append(TextUtil.color("&#7db597[Rate]")
                        .hoverEvent(HoverEvent.showText(TextUtil.color("&#7db597Click here &fto rate &#48ab76" + w.getName())))
                        .clickEvent(ClickEvent.runCommand(base + " rate " + w.getName())));
        if (warps.canManage(player, w)) {
            actions = actions.append(TextUtil.color("  "))
                    .append(TextUtil.color("&#7db597[Manage]")
                            .hoverEvent(HoverEvent.showText(TextUtil.color("&#7db597Click here &fto manage &#48ab76" + w.getName())))
                            .clickEvent(ClickEvent.runCommand(base + " manage " + w.getName())));
        }
        player.sendMessage(actions);
    }

    private void sendHelp(Player player) {
        String base = "/" + plugin.getBaseCommand();
        player.sendMessage(TextUtil.color("&8• &#48ab76Evergreen Warps Commands &8•"));
        player.sendMessage(TextUtil.color("&#48ab76" + base + " &8— &fOpen the Player Warps menu"));
        player.sendMessage(TextUtil.color("&#48ab76" + base + " <name> &8— &fTeleport directly to a warp"));
        player.sendMessage(TextUtil.color("&#48ab76" + base + " set <name> &8— &fCreate a warp where you stand"));
        player.sendMessage(TextUtil.color("&#48ab76" + base + " manage <name> &8— &fOpen the Manage Warp menu"));
        player.sendMessage(TextUtil.color("&#48ab76" + base + " info <name> &8| &#48ab76" + base + " my &8| &#48ab76" + base + " fav &8| &#48ab76" + base + " history &8| &#48ab76" + base + " search &8| &#48ab76" + base + " near &8| &#48ab76" + base + " rtp"));
        player.sendMessage(TextUtil.color("&#48ab76" + base + " rate <name> &8| &#48ab76" + base + " category <name> &8| &#48ab76" + base + " desc <name> &8| &#48ab76" + base + " reposition <name>"));
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        if (command.getName().equalsIgnoreCase("categorizewarp")
                || command.getName().equalsIgnoreCase("twcategorize")) {
            if (args.length == 1 && sender instanceof Player p) {
                return filterPrefix(warps.getWarpsByOwner(p.getUniqueId()).stream().map(PlayerWarp::getName).toList(), args[0]);
            }
            return List.of();
        }

        if (args.length == 1) {
            List<String> suggestions = new ArrayList<>();
            for (String sub : SUBCOMMANDS) {
                if (sub.equals("admin") && !sender.hasPermission("pw.admin")) continue;
                suggestions.add(sub);
            }
            for (PlayerWarp w : warps.getAllWarps()) {
                if (w.isLocked() && (!(sender instanceof Player p) || !warps.canManage(p, w))) continue;
                suggestions.add(w.getName());
            }
            return filterPrefix(suggestions, args[0]);
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (sub) {
                case "open", "menu", "hub" ->
                        filterPrefix(List.of("all", "shops", "community", "minigames", "others", "mywarps", "favourite", "visitedwarps"), args[1]);
                case "top" ->
                        filterPrefix(List.of("monthly", "visits", "rating", "favourites", "newest"), args[1]);
                case "player", "owner", "by" ->
                        filterPrefix(warps.getAllOwnerNames(), args[1]);
                case "tp", "visit", "go", "info", "rate", "fav", "favourite", "favorite" ->
                        filterPrefix(warps.getAllWarps().stream().map(PlayerWarp::getName).toList(), args[1]);
                case "sponsor" -> {
                    List<String> opts = new ArrayList<>();
                    opts.add("remove");
                    if (sender instanceof Player p && !p.hasPermission("pw.admin")) {
                        warps.getWarpsByOwner(p.getUniqueId()).forEach(w -> opts.add(w.getName()));
                    } else {
                        warps.getAllWarps().forEach(w -> opts.add(w.getName()));
                    }
                    yield filterPrefix(opts, args[1]);
                }
                case "manage", "edit", "settings", "remove", "delete", "desc", "description", "category", "cat",
                     "icon", "reposition", "relocate", "move", "rename", "lock", "unlock", "password", "pw",
                     "ban", "unban", "whitelist", "setowner", "transfer" -> {
                    List<String> names = (sender instanceof Player p && !p.hasPermission("pw.admin"))
                            ? warps.getWarpsByOwner(p.getUniqueId()).stream().map(PlayerWarp::getName).toList()
                            : warps.getAllWarps().stream().map(PlayerWarp::getName).toList();
                    yield filterPrefix(names, args[1]);
                }
                case "list", "all" -> filterPrefix(List.of("all", "shops", "community", "minigames", "others"), args[1]);
                case "admin" -> (sender.hasPermission("pw.admin") || sender.hasPermission("pw.admin.*"))
                        ? filterPrefix(List.of("reload", "audit", "delete", "purge-world", "removeall", "transferall", "remove-sponsor", "unsponsor", "purge-monthly", "refresh-spotlight", "migrate-playerwarps"), args[1])
                        : List.of();
                default -> List.of();
            };
        }

        if (args.length == 3) {
            return switch (sub) {
                case "category", "cat" -> filterPrefix(List.of("shops", "community", "minigames", "others"), args[2]);
                case "icon" -> filterPrefix(List.of("reset"), args[2]);
                case "password", "pw" -> filterPrefix(List.of("clear"), args[2]);
                case "rate" -> filterPrefix(List.of("5", "4", "3", "2", "1"), args[2]);
                case "sponsor" -> {
                    if (args[1].equalsIgnoreCase("remove") || args[1].equalsIgnoreCase("cancel")) {
                        List<String> sponsored = warps.getActiveSponsors().values().stream()
                                .filter(w -> !(sender instanceof Player p) || w.isOwner(p.getUniqueId()) || warps.isSponsorAdmin(p) || warps.hasAdminBypass(p))
                                .map(PlayerWarp::getName).toList();
                        yield filterPrefix(sponsored, args[2]);
                    }
                    yield filterPrefix(List.of("remove", "1", "2", "3", "4", "5", "6", "7"), args[2]);
                }
                case "ban", "unban", "setowner", "transfer" ->
                        filterPrefix(visibleOnlineNames(sender), args[2]);
                case "whitelist" -> filterPrefix(List.of("toggle", "add", "remove", "list"), args[2]);
                case "admin" -> {
                    if (!sender.hasPermission("pw.admin") && !sender.hasPermission("pw.admin.*")) yield List.of();
                    if (args[1].equalsIgnoreCase("migrate-playerwarps")) yield filterPrefix(List.of("confirm"), args[2]);
                    if (args[1].equalsIgnoreCase("purge-world")) {
                        yield filterPrefix(Bukkit.getWorlds().stream().map(org.bukkit.World::getName).toList(), args[2]);
                    }
                    if (args[1].equalsIgnoreCase("removeall") || args[1].equalsIgnoreCase("transferall")) {
                        yield filterPrefix(visibleOnlineNames(sender), args[2]);
                    }
                    if (args[1].equalsIgnoreCase("audit")) {
                        yield filterPrefix(List.of("90", "180", "365"), args[2]);
                    }
                    if (args[1].equalsIgnoreCase("delete") || args[1].equalsIgnoreCase("remove-sponsor") || args[1].equalsIgnoreCase("unsponsor")) {
                        yield filterPrefix(warps.getAllWarps().stream().map(PlayerWarp::getName).toList(), args[2]);
                    }
                    yield List.of();
                }
                default -> List.of();
            };
        }

        if (args.length == 4 && sub.equals("whitelist")) {
            return filterPrefix(visibleOnlineNames(sender), args[3]);
        }

        return List.of();
    }

    private static List<String> visibleOnlineNames(CommandSender sender) {
        Player viewer = sender instanceof Player p ? p : null;
        List<String> names = new ArrayList<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (viewer == null || viewer.canSee(online)) {
                names.add(online.getName());
            }
        }
        return names;
    }

    private static List<String> filterPrefix(List<String> pool, String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String item : pool) {
            if (item.toLowerCase(Locale.ROOT).startsWith(lower)) {
                out.add(item);
                if (out.size() >= 60) break;
            }
        }
        return out;
    }
}
