package ever.green.warps.command;

import ever.green.warps.EvergreenWarpsPlugin;
import ever.green.warps.gui.WarpGuiHolder;
import ever.green.warps.manager.WarpManager;
import ever.green.warps.migration.PlayerWarpsMigrator;
import ever.green.warps.model.PlayerWarp;
import ever.green.warps.model.WarpCategory;
import ever.green.warps.model.WarpSort;
import ever.green.warps.util.TextUtil;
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
import java.util.Optional;
import java.util.Set;

/**
 * Warp-aware command handler for /w, /pw, /pwarp, /warps, /playerwarps, and /categorizewarp.
 * Never lets multi-arg subcommands (like "tags", "ban", "rate", "cost") hijack /w <existingWarpName>.
 */
public class WarpCommand implements CommandExecutor, TabCompleter {

    private static final Set<String> HUB_SINGLE_COMMANDS = Set.of(
            "open", "menu", "hub", "my", "mine", "fav", "favs", "favourite", "favourites",
            "favorite", "favorites", "history", "visited", "recent", "search", "rtp", "random", "?"
    );

    private static final List<String> SUBCOMMANDS = List.of(
            "open", "tp", "list", "my", "fav", "history", "search", "rtp",
            "set", "remove", "manage", "desc", "category", "icon",
            "relocate", "rename", "lock", "password", "cost", "rate",
            "ban", "unban", "whitelist", "transfer", "sponsor", "help", "admin"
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
        if (command.getName().equalsIgnoreCase("categorizewarp")) {
            return handleCategorizeCommand(sender, args);
        }

        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Loaded &#48ab76" + warps.getAllWarps().size() + " &fwarps. Use &#7db597/w admin migrate-playerwarps confirm&f."));
                return true;
            }
            plugin.getGuiManager().openHub(player);
            return true;
        }

        String first = args[0];
        String lower = first.toLowerCase(Locale.ROOT);

        // Admin subcommand (works from console too)
        if (lower.equals("admin")) {
            return handleAdmin(sender, args);
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Only players can use this subcommand."));
            return true;
        }

        // Warp-aware single-arg routing:
        // If a warp with this exact name exists and isn't a reserved single-word menu screen, teleport immediately!
        if (args.length == 1 && !HUB_SINGLE_COMMANDS.contains(lower)) {
            Optional<PlayerWarp> direct = warps.getWarp(first);
            if (direct.isPresent()) {
                warps.teleportPlayer(player, direct.get());
                return true;
            }
        }

        switch (lower) {
            case "open", "menu", "hub" -> {
                plugin.getGuiManager().openHub(player);
                return true;
            }
            case "tp", "visit", "go" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w tp <warp> [password]"));
                    return true;
                }
                Optional<PlayerWarp> target = warps.getWarp(args[1]);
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
                        plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.ALL, null, WarpSort.VISITS, null, 0);
                    } else {
                        WarpCategory cat = WarpCategory.fromString(catArg);
                        plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.CATEGORY, cat, WarpSort.VISITS, null, 0);
                    }
                } else {
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.ALL, null, WarpSort.VISITS, null, 0);
                }
                return true;
            }
            case "my", "mine" -> {
                plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.MY_WARPS, null, WarpSort.ALPHABETICAL, null, 0);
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
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.FAVOURITES, null, WarpSort.VISITS, null, 0);
                }
                return true;
            }
            case "history", "visited", "recent" -> {
                plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.HISTORY, null, WarpSort.VISITS, null, 0);
                return true;
            }
            case "search", "find" -> {
                if (args.length >= 2) {
                    String q = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.SEARCH, null, WarpSort.VISITS, q, 0);
                } else {
                    plugin.getDialogManager().openSearchDialog(player, null);
                }
                return true;
            }
            case "rtp", "random" -> {
                plugin.getGuiManager().teleportRandomWarp(player);
                return true;
            }
            case "set", "create" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w set <name>"));
                    return true;
                }
                WarpManager.ActionResult r = warps.createWarp(player, args[1]);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                return true;
            }
            case "remove", "delete", "del" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w remove <warp>"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                target.ifPresent(w -> plugin.getDialogManager().openDeleteConfirm(player, w));
                return true;
            }
            case "manage", "edit" -> {
                if (args.length < 2) {
                    plugin.getGuiManager().openBrowser(player, WarpGuiHolder.Screen.MY_WARPS, null, WarpSort.ALPHABETICAL, null, 0);
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                target.ifPresent(w -> plugin.getDialogManager().openManageWarp(player, w));
                return true;
            }
            case "desc", "description" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w desc <warp> [description]"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                if (args.length == 2) {
                    plugin.getDialogManager().openDescriptionDialog(player, target.get(), target.get().getDescription(), null);
                } else {
                    String text = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
                    warps.setDescription(target.get(), text.equalsIgnoreCase("clear") ? null : text);
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Updated description for &#48ab76" + target.get().getName() + "&f!"));
                }
                return true;
            }
            case "category", "cat" -> {
                // Support both `/w category <warp> [cat]` and legacy `/pw category set <warp> <cat>`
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
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w icon <warp> [reset]"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                if (args.length >= 3 && args[2].equalsIgnoreCase("reset")) {
                    warps.resetIcon(target.get());
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Reset icon for &#48ab76" + target.get().getName() + "&f."));
                } else {
                    WarpManager.ActionResult r = warps.setIconFromItem(target.get(), player.getInventory().getItemInMainHand());
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                }
                return true;
            }
            case "relocate", "move", "reset" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w relocate <warp>"));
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
                boolean newLock = lower.equals("lock") ? !target.get().isLocked() : false;
                warps.setLocked(target.get(), newLock);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp &#48ab76" + target.get().getName()
                        + " &fis now " + (newLock ? "&clocked" : "&#48ab76unlocked") + "&f."));
                return true;
            }
            case "password", "pw" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w password <warp> [password|clear]"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                if (args.length == 2) {
                    plugin.getDialogManager().openSetPasswordDialog(player, target.get(), null);
                } else {
                    String val = args[2].equalsIgnoreCase("clear") || args[2].equalsIgnoreCase("remove") ? null : args[2];
                    warps.setPassword(target.get(), val);
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + (val == null
                            ? "Removed password from &#48ab76" + target.get().getName() + "&f."
                            : "Updated password for &#48ab76" + target.get().getName() + "&f.")));
                }
                return true;
            }
            case "cost", "fee" -> {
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
                        WarpManager.ActionResult r = warps.rateWarp(player, target.get(), stars);
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                    } catch (NumberFormatException e) {
                        player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cEnter a rating from 1 to 5."));
                    }
                }
                return true;
            }
            case "ban" -> {
                if (args.length < 3) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w ban <warp> <player> [reason]"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                OfflinePlayer op = Bukkit.getOfflinePlayer(args[2]);
                String reason = args.length >= 4 ? String.join(" ", Arrays.copyOfRange(args, 3, args.length)) : null;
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
                WarpManager.ActionResult r = warps.unbanPlayer(target.get(), Bukkit.getOfflinePlayer(args[2]));
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                return true;
            }
            case "whitelist" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w whitelist <warp> [toggle|add|remove] [player]"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                if (args.length == 2) {
                    plugin.getDialogManager().openWhitelistDialog(player, target.get(), null);
                } else if (args[2].equalsIgnoreCase("toggle")) {
                    warps.setWhitelistEnabled(target.get(), !target.get().isWhitelistEnabled());
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Whitelist mode for &#48ab76" + target.get().getName()
                            + " &fis now " + (target.get().isWhitelistEnabled() ? "&#48ab76ON" : "&7OFF") + "&f."));
                } else if (args[2].equalsIgnoreCase("add") && args.length >= 4) {
                    WarpManager.ActionResult r = warps.addWhitelist(target.get(), Bukkit.getOfflinePlayer(args[3]));
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + r.message()));
                } else if (args[2].equalsIgnoreCase("remove") && args.length >= 4) {
                    WarpManager.ActionResult r = warps.removeWhitelist(target.get(), Bukkit.getOfflinePlayer(args[3]));
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + r.message()));
                }
                return true;
            }
            case "transfer" -> {
                if (args.length < 3) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w transfer <warp> <player>"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                WarpManager.ActionResult r = warps.transferWarp(player, target.get(), Bukkit.getOfflinePlayer(args[2]));
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (r.ok() ? "" : "&c") + r.message()));
                return true;
            }
            case "sponsor" -> {
                if (args.length < 2) {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w sponsor <warp> [slot]"));
                    return true;
                }
                Optional<PlayerWarp> target = requireManagedWarp(player, args[1]);
                if (target.isEmpty()) return true;
                if (args.length == 2) {
                    plugin.getDialogManager().openSponsorSlotsForWarp(player, target.get(), null);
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
                // Fallback: treat args[0] as warp name (with optional password in args[1])
                Optional<PlayerWarp> direct = warps.getWarp(first);
                if (direct.isPresent()) {
                    warps.teleportPlayer(player, direct.get(), args.length >= 2 ? args[1] : null);
                } else {
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No warp named &#7db597" + first + " &fwas found. Try &#48ab76/w search " + first + "&f."));
                }
                return true;
            }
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
        if (!sender.hasPermission("pw.admin")) {
            sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "&cYou don't have permission to use admin warp commands."));
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Admin commands: &#7db597reload&f, &#7db597delete <warp>&f, &#7db597remove-sponsor <warp>&f, &#7db597migrate-playerwarps confirm"));
            return true;
        }
        String sub = args[1].toLowerCase(Locale.ROOT);
        switch (sub) {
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
            case "remove-sponsor" -> {
                if (args.length < 3) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Usage: &#7db597/w admin remove-sponsor <warp>"));
                    return true;
                }
                Optional<PlayerWarp> w = warps.getWarp(args[2]);
                if (w.isEmpty()) {
                    sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp not found."));
                    return true;
                }
                warps.removeSponsor(w.get());
                sender.sendMessage(TextUtil.color(TextUtil.PREFIX + "Cleared sponsor from &#48ab76" + w.get().getName() + "&f."));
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

    private void sendHelp(Player player) {
        player.sendMessage(TextUtil.color("&8• &#48ab76Evergreen Warps Commands &8•"));
        player.sendMessage(TextUtil.color("&#48ab76/w &8— &fOpen the Player Warps menu"));
        player.sendMessage(TextUtil.color("&#48ab76/w <name> &8— &fTeleport directly to a warp"));
        player.sendMessage(TextUtil.color("&#48ab76/w set <name> &8— &fCreate a warp where you stand"));
        player.sendMessage(TextUtil.color("&#48ab76/w manage <name> &8— &fOpen the Manage Warp menu"));
        player.sendMessage(TextUtil.color("&#48ab76/w my &8| &#48ab76/w fav &8| &#48ab76/w history &8| &#48ab76/w search &8| &#48ab76/w rtp"));
        player.sendMessage(TextUtil.color("&#48ab76/w rate <name> &8| &#48ab76/w category <name> &8| &#48ab76/w desc <name>"));
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        if (command.getName().equalsIgnoreCase("categorizewarp")) {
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
                suggestions.add(w.getName());
            }
            return filterPrefix(suggestions, args[0]);
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (sub) {
                case "tp", "visit", "go", "rate", "fav", "favourite", "favorite" ->
                        filterPrefix(warps.getAllWarps().stream().map(PlayerWarp::getName).toList(), args[1]);
                case "manage", "edit", "remove", "delete", "desc", "description", "category", "cat",
                     "icon", "relocate", "move", "rename", "lock", "unlock", "password", "pw",
                     "cost", "fee", "ban", "unban", "whitelist", "transfer", "sponsor" -> {
                    List<String> names = (sender instanceof Player p && !p.hasPermission("pw.admin"))
                            ? warps.getWarpsByOwner(p.getUniqueId()).stream().map(PlayerWarp::getName).toList()
                            : warps.getAllWarps().stream().map(PlayerWarp::getName).toList();
                    yield filterPrefix(names, args[1]);
                }
                case "list", "all" -> filterPrefix(List.of("all", "shops", "community", "minigames", "others"), args[1]);
                case "admin" -> sender.hasPermission("pw.admin")
                        ? filterPrefix(List.of("reload", "delete", "remove-sponsor", "migrate-playerwarps"), args[1])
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
                case "ban", "unban", "transfer" ->
                        filterPrefix(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[2]);
                case "whitelist" -> filterPrefix(List.of("toggle", "add", "remove"), args[2]);
                case "admin" -> {
                    if (!sender.hasPermission("pw.admin")) yield List.of();
                    if (args[1].equalsIgnoreCase("migrate-playerwarps")) yield filterPrefix(List.of("confirm"), args[2]);
                    if (args[1].equalsIgnoreCase("delete") || args[1].equalsIgnoreCase("remove-sponsor")) {
                        yield filterPrefix(warps.getAllWarps().stream().map(PlayerWarp::getName).toList(), args[2]);
                    }
                    yield List.of();
                }
                default -> List.of();
            };
        }

        if (args.length == 4 && sub.equals("whitelist")) {
            return filterPrefix(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[3]);
        }

        return List.of();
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
