package ever.green.warps.gui;

import ever.green.warps.EvergreenWarpsPlugin;
import ever.green.warps.manager.WarpManager;
import ever.green.warps.model.PlayerWarp;
import ever.green.warps.model.WarpCategory;
import ever.green.warps.model.WarpSort;
import ever.green.warps.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Evergreen-themed Chest GUIs with 1:1 layout parity to live PlayerWarps:
 * - Category Hub (/w): exact live category bar, 7 Sponsor Slots (row 2),
 *   7 Daily Random Spotlight warps (row 3), exact live shortcut slots, plus My Warps / Search / History.
 * - Paginated Browser: 45 warps/page (rows 0-4) + Evergreen navigation bar (row 5),
 *   Monthly Visits + Total Visits + Coordinates + Created Date + Rating + Safe Status.
 */
public class WarpGuiManager implements Listener {

    private static final int BROWSER_PAGE_SIZE = 45;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy")
            .withZone(ZoneId.systemDefault());

    private final EvergreenWarpsPlugin plugin;
    private final WarpManager warps;

    public WarpGuiManager(EvergreenWarpsPlugin plugin, WarpManager warps) {
        this.plugin = plugin;
        this.warps = warps;
    }

    public void closeAllOpenGuis() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            try {
                if (p.getOpenInventory().getTopInventory().getHolder() instanceof WarpGuiHolder) {
                    p.closeInventory();
                }
            } catch (Throwable ignored) {}
        }
    }

    // ---- Hub Menu (/w) — 1:1 Slot Parity ----

    public void openHub(Player player) {
        WarpGuiHolder holder = new WarpGuiHolder(WarpGuiHolder.Screen.HUB, null, WarpSort.MONTHLY_VISITS, null, 0, 1);
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.centerGuiTitle("&8• &#48ab76Player Warps &8•"));
        holder.setInventory(inv);

        fillHubBackdrop(inv);

        // Row 0: Close (0), Categories (2,3,5,6), All Warps (4), Random Warp (8)
        inv.setItem(0, TextUtil.makeIcon(Material.RED_STAINED_GLASS_PANE, "&8« &cClose Menu", false,
                List.of("&7Click to close the warps menu.")));

        for (WarpCategory cat : WarpCategory.values()) {
            int count = warps.getWarpsByCategory(cat).size();
            inv.setItem(cat.getHubSlot(), TextUtil.makeIcon(
                    cat.getIcon(),
                    "&#48ab76" + cat.getDisplayName(),
                    false,
                    List.of(
                            "&7" + cat.getDescription(),
                            "",
                            "&7Warps: &#7db597" + count,
                            "",
                            "&#7db597Click here &fto browse!"
                    )
            ));
        }

        inv.setItem(4, TextUtil.makeIcon(
                Material.COMPASS,
                "&#48ab76All Player Warps",
                true,
                List.of(
                        "&7Browse every public player warp on Evergreen!",
                        "",
                        "&7Total Warps: &#7db597" + warps.getPublicWarpCount(),
                        "",
                        "&#7db597Click here &fto view all warps!"
                )
        ));

        inv.setItem(8, TextUtil.makeIcon(
                Material.ENDER_PEARL,
                "&#48ab76Random Warp &8| &f/" + plugin.getBaseCommand() + " rtp",
                false,
                List.of(
                        "&7Feeling adventurous? Teleport to a",
                        "&7random public player warp!",
                        "",
                        "&#7db597Click here &fto teleport!"
                )
        ));

        // Row 2 (slots 19..25): 7 Sponsor Slots (1:1 live $250 / 7 days)
        Map<Integer, PlayerWarp> activeSponsors = warps.getActiveSponsors();
        long playerSponsorCd = warps.isSponsorAdmin(player)
                ? 0L : warps.getSponsorCooldownRemainingSeconds(player.getUniqueId());

        for (WarpManager.SponsorSlotConfig cfg : warps.getSponsorSlotConfigs().values()) {
            int guiSlot = cfg.guiSlot();
            if (guiSlot < 0 || guiSlot >= 54) continue;
            PlayerWarp sponsored = activeSponsors.get(cfg.slot());
            if (sponsored != null) {
                inv.setItem(guiSlot, buildWarpItem(player, sponsored, true, false));
                holder.getWarpSlots().put(guiSlot, sponsored);
            } else if (playerSponsorCd > 0) {
                inv.setItem(guiSlot, TextUtil.makeIcon(
                        Material.BARRIER,
                        "&cSponsor Cooldown",
                        false,
                        List.of(
                                "&7Sponsor Slot #" + cfg.slot() + " is open,",
                                "&7but you are on sponsor cooldown.",
                                "",
                                "&7Time left: &#7db597" + TextUtil.formatDuration(playerSponsorCd)
                        )
                ));
            } else {
                inv.setItem(guiSlot, TextUtil.makeIcon(
                        Material.NETHER_STAR,
                        "&#7db597Sponsor Slot #" + cfg.slot(),
                        false,
                        List.of(
                                "&7Feature your warp right at the top of &f/" + plugin.getBaseCommand() + "&7!",
                                "",
                                "&7Price: &#48ab76" + plugin.getHooks().formatMoney(cfg.price()),
                                "&7Duration: &#7db597" + TextUtil.formatDuration(cfg.durationSeconds()),
                                "",
                                "&#7db597Click here &fto sponsor one of your warps!"
                        )
                ));
                holder.getEmptySponsorSlots().put(guiSlot, cfg.slot());
            }
        }

        // Row 3 (slots 28..34): 7 Daily Random Spotlight Warps (1:1 with live leaderboard)
        if (plugin.getConfig().getBoolean("daily-spotlight.enabled", true)) {
            List<Integer> spotlightSlots = plugin.getConfig().getIntegerList("daily-spotlight.gui-slots");
            List<PlayerWarp> spotlight = warps.getDailySpotlightWarps();
            for (int i = 0; i < spotlightSlots.size(); i++) {
                int guiSlot = spotlightSlots.get(i);
                if (guiSlot < 0 || guiSlot >= 54) continue;
                if (i < spotlight.size()) {
                    PlayerWarp w = spotlight.get(i);
                    inv.setItem(guiSlot, buildWarpItem(player, w, false, true));
                    holder.getWarpSlots().put(guiSlot, w);
                }
            }
        }

        // Row 5 (slots 45..53): Exact live shortcut slots + Personal Tools
        int ownedCount = warps.getWarpsByOwner(player.getUniqueId()).size();
        int limit = warps.getWarpLimit(player);
        String limitText = limit == Integer.MAX_VALUE ? "∞" : String.valueOf(limit);

        ItemStack myWarpsHead = new ItemStack(Material.PLAYER_HEAD);
        if (myWarpsHead.getItemMeta() instanceof SkullMeta meta) {
            meta.setOwningPlayer(player);
            meta.displayName(TextUtil.color("&#48ab76My Warps"));
            meta.lore(TextUtil.lore(
                    "&7View and manage the warps you own.",
                    "",
                    "&7Owned: &#7db597" + ownedCount + " &8/ &#7db597" + limitText,
                    "",
                    "&#7db597Click here &fto manage your warps!"
            ));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            myWarpsHead.setItemMeta(meta);
        }
        inv.setItem(45, myWarpsHead);

        inv.setItem(48, TextUtil.makeIcon(
                Material.OAK_SIGN,
                "&#48ab76Search Warps",
                false,
                List.of(
                        "&7Search by warp name, owner,",
                        "&7description, or category.",
                        "",
                        "&#7db597Click here &fto search!"
                )
        ));

        long favCount = warps.getAllWarps().stream().filter(w -> w.isFavouritedBy(player.getUniqueId())).count();
        inv.setItem(49, TextUtil.makeIcon(
                Material.ENCHANTED_GOLDEN_APPLE,
                "&#48ab76Favourite Warps",
                false,
                List.of(
                        "&7Quick access to warps you've starred.",
                        "",
                        "&7Favourites: &#7db597" + favCount,
                        "",
                        "&#7db597Click here &fto open favourites!"
                )
        ));

        int historyCount = warps.getRecentHistory(player.getUniqueId()).size();
        inv.setItem(50, TextUtil.makeIcon(
                Material.CLOCK,
                "&#48ab76Visited History",
                false,
                List.of(
                        "&7Jump back to warps you recently visited.",
                        "",
                        "&7Recent Warps: &#7db597" + historyCount,
                        "",
                        "&#7db597Click here &fto view history!"
                )
        ));

        // Server shortcuts (exact live slots: 46 Crates, 47 Spawn, 51 Tutorial, 52 Enchanting Spot)
        ConfigurationSection shortcuts = plugin.getConfig().getConfigurationSection("shortcuts");
        if (shortcuts != null) {
            for (String key : shortcuts.getKeys(false)) {
                int slot = shortcuts.getInt(key + ".slot", -1);
                if (slot < 0 || slot >= 54) continue;
                String name = shortcuts.getString(key + ".name", "&#48ab76" + key);
                String loreLine = shortcuts.getString(key + ".lore", "&7Click to teleport!");
                Material mat = Material.matchMaterial(shortcuts.getString(key + ".material", "COMPASS"));
                String cmd = shortcuts.getString(key + ".command", "");
                inv.setItem(slot, TextUtil.makeIcon(mat, name, false, List.of(
                        loreLine, "", "&#7db597Click here &fto teleport!"
                )));
                if (!cmd.isBlank()) holder.getShortcutCommands().put(slot, cmd);
            }
        }

        inv.setItem(53, TextUtil.makeIcon(
                Material.OAK_HANGING_SIGN,
                "&#7db597Create a Warp",
                false,
                List.of(
                        "&7Stand where you want players to arrive",
                        "&7and run &#48ab76/" + plugin.getBaseCommand() + " set <name>&7!",
                        "",
                        "&7Customize anytime with &#48ab76/" + plugin.getBaseCommand() + " manage <name>&7.",
                        "&7Your limit: &#7db597" + ownedCount + " &8/ &#7db597" + limitText
                )
        ));

        player.openInventory(inv);
    }

    public void openPlayerWarps(Player viewer, java.util.UUID ownerUuid, String ownerName, WarpSort sort, int page) {
        if (viewer.getUniqueId().equals(ownerUuid)) {
            openBrowser(viewer, WarpGuiHolder.Screen.MY_WARPS, null, sort != null ? sort : WarpSort.ALPHABETICAL, null, page);
            return;
        }
        WarpSort effectiveSort = sort != null ? sort : WarpSort.ALPHABETICAL;
        boolean showLocked = viewer.hasPermission("pw.admin") || viewer.hasPermission("pw.admin.*") || viewer.hasPermission("pw.admin.bypass");
        List<PlayerWarp> allOwned = warps.queryWarps(null, null, ownerUuid, null, effectiveSort);
        List<PlayerWarp> list = showLocked ? allOwned : allOwned.stream().filter(w -> !w.isLocked()).toList();

        int totalPages = Math.max(1, (int) Math.ceil((double) list.size() / BROWSER_PAGE_SIZE));
        int safePage = Math.max(0, Math.min(page, totalPages - 1));
        String title = "&8• &#48ab76" + truncate(ownerName, 14) + "'s Warps &8(&f" + (safePage + 1) + "&8/&f" + totalPages + "&8) •";

        WarpGuiHolder holder = new WarpGuiHolder(WarpGuiHolder.Screen.PLAYER_WARPS, null, effectiveSort, null, safePage, totalPages);
        holder.setViewOwner(ownerUuid, ownerName);
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.centerGuiTitle(title));
        holder.setInventory(inv);

        ItemStack greenPane = makePane(Material.GREEN_STAINED_GLASS_PANE);
        ItemStack grayPane = makePane(Material.GRAY_STAINED_GLASS_PANE);
        for (int i = 45; i < 54; i++) {
            inv.setItem(i, (i % 2 == 0) ? grayPane : greenPane);
        }

        int start = safePage * BROWSER_PAGE_SIZE;
        if (list.isEmpty()) {
            inv.setItem(22, TextUtil.makeIcon(Material.DEAD_BUSH, "&#7db597No Warps Found", false,
                    List.of("&7" + ownerName + " has no public warps right now.")));
        } else {
            for (int i = 0; i < BROWSER_PAGE_SIZE && (start + i) < list.size(); i++) {
                PlayerWarp w = list.get(start + i);
                inv.setItem(i, buildWarpItem(viewer, w, false, false));
                holder.getWarpSlots().put(i, w);
            }
        }

        inv.setItem(45, TextUtil.makeIcon(Material.BOOK, "&#7db597Back to Hub", false,
                List.of("&7Return to the main Player Warps menu.")));
        if (safePage > 0) {
            inv.setItem(48, TextUtil.makeIcon(Material.ARROW, "&#48ab76Previous Page", false,
                    List.of("&7Go to page &f" + safePage + "&7.")));
        }
        inv.setItem(49, TextUtil.makeIcon(Material.BARRIER, "&cClose", false,
                List.of("&7Close the warps menu.")));
        if (safePage + 1 < totalPages) {
            inv.setItem(50, TextUtil.makeIcon(Material.ARROW, "&#48ab76Next Page", false,
                    List.of("&7Go to page &f" + (safePage + 2) + "&7.")));
        }
        inv.setItem(52, TextUtil.makeIcon(Material.HOPPER, "&#48ab76Sort: &#7db597" + effectiveSort.getLabel(), false,
                List.of("&7Current: &f" + effectiveSort.getLabel(), "&7Next: &#7db597" + effectiveSort.next().getLabel(), "", "&#7db597Click here &fto cycle sort!")));
        inv.setItem(53, TextUtil.makeIcon(Material.ENDER_PEARL, "&#48ab76My Warps", false,
                List.of("&7View and manage your own warps.")));

        viewer.openInventory(inv);
    }

    // ---- Paginated Browser Menu (45 warps/page, 1:1 capacity) ----

    public void openBrowser(Player player, WarpGuiHolder.Screen screen, WarpCategory category,
                            WarpSort sort, String searchQuery, int page) {
        WarpSort effectiveSort = sort != null ? sort : WarpSort.MONTHLY_VISITS;
        List<PlayerWarp> list = switch (screen) {
            case ALL -> warps.queryWarps(null, null, null, null, effectiveSort);
            case CATEGORY -> warps.queryWarps(category, null, null, null, effectiveSort);
            case MY_WARPS -> warps.queryWarps(null, null, player.getUniqueId(), null, effectiveSort);
            case FAVOURITES -> warps.queryWarps(null, null, null, player.getUniqueId(), effectiveSort);
            case SEARCH -> warps.queryWarps(category, searchQuery, null, null, effectiveSort);
            case HISTORY -> warps.getRecentHistory(player.getUniqueId());
            default -> List.of();
        };

        int totalPages = Math.max(1, (int) Math.ceil((double) list.size() / BROWSER_PAGE_SIZE));
        int safePage = Math.max(0, Math.min(page, totalPages - 1));

        String pageSuffix = " &8(&f" + (safePage + 1) + "&8/&f" + totalPages + "&8) •";
        String title = switch (screen) {
            case ALL -> "&8• &#48ab76All Warps" + pageSuffix;
            case CATEGORY -> "&8• &#48ab76" + (category != null ? category.getDisplayName() : "Warps") + pageSuffix;
            case MY_WARPS -> "&8• &#48ab76My Warps" + pageSuffix;
            case FAVOURITES -> "&8• &#48ab76Favourite Warps" + pageSuffix;
            case HISTORY -> "&8• &#48ab76Visited History" + pageSuffix;
            case SEARCH -> "&8• &#48ab76Search: &f" + truncate(searchQuery, 12) + pageSuffix;
            default -> "&8• &#48ab76Player Warps" + pageSuffix;
        };

        WarpGuiHolder holder = new WarpGuiHolder(screen, category, effectiveSort, searchQuery, safePage, totalPages);
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.centerGuiTitle(title));
        holder.setInventory(inv);

        // Fill bottom navigation bar background (slots 45..53)
        ItemStack greenPane = makePane(Material.GREEN_STAINED_GLASS_PANE);
        ItemStack grayPane = makePane(Material.GRAY_STAINED_GLASS_PANE);
        for (int i = 45; i < 54; i++) {
            inv.setItem(i, (i % 2 == 0) ? grayPane : greenPane);
        }

        int start = safePage * BROWSER_PAGE_SIZE;
        if (list.isEmpty()) {
            inv.setItem(22, TextUtil.makeIcon(
                    Material.DEAD_BUSH,
                    "&#7db597No Warps Found",
                    false,
                    List.of(
                            "&7There are no warps matching this view yet.",
                            "",
                            screen == WarpGuiHolder.Screen.MY_WARPS
                                    ? "&7Create one with &#48ab76/" + plugin.getBaseCommand() + " set <name>&7!"
                                    : "&7Try another category or search term."
                    )
            ));
        } else {
            for (int i = 0; i < BROWSER_PAGE_SIZE && (start + i) < list.size(); i++) {
                PlayerWarp w = list.get(start + i);
                inv.setItem(i, buildWarpItem(player, w, false, false));
                holder.getWarpSlots().put(i, w);
            }
        }

        // Bottom controls (1:1 slot feel with live playerwarp.yml)
        inv.setItem(45, TextUtil.makeIcon(Material.BOOK, "&#7db597Back to Hub", false,
                List.of("&7Return to the main Player Warps menu.")));

        List<String> searchLore = new ArrayList<>();
        if (searchQuery != null && !searchQuery.isBlank()) {
            searchLore.add("&7Active filter: &f" + searchQuery);
            searchLore.add("");
            searchLore.add("&#7db597Left-Click &fto search again");
            searchLore.add("&#7db597Right-Click &fto clear filter");
        } else {
            searchLore.add("&7Filter warps by name, owner, or description.");
            searchLore.add("");
            searchLore.add("&#7db597Click here &fto search!");
        }
        inv.setItem(46, TextUtil.makeIcon(Material.OAK_SIGN, "&#48ab76Search", false, searchLore));

        if (safePage > 0) {
            inv.setItem(48, TextUtil.makeIcon(Material.ARROW, "&#48ab76Previous Page", false,
                    List.of("&7Go to page &f" + safePage + "&7.")));
        }

        inv.setItem(49, TextUtil.makeIcon(Material.BARRIER, "&cClose", false,
                List.of("&7Close the warps menu.")));

        if (safePage + 1 < totalPages) {
            inv.setItem(50, TextUtil.makeIcon(Material.ARROW, "&#48ab76Next Page", false,
                    List.of("&7Go to page &f" + (safePage + 2) + "&7.")));
        }

        if (screen != WarpGuiHolder.Screen.HISTORY) {
            inv.setItem(52, TextUtil.makeIcon(Material.HOPPER, "&#48ab76Sort: &#7db597" + effectiveSort.getLabel(), false,
                    List.of(
                            "&7Current: &f" + effectiveSort.getLabel(),
                            "&7Next: &#7db597" + effectiveSort.next().getLabel(),
                            "",
                            "&#7db597Click here &fto cycle sort!"
                    )));
        }

        if (screen == WarpGuiHolder.Screen.MY_WARPS) {
            inv.setItem(53, TextUtil.makeIcon(Material.COMPASS, "&#48ab76All Warps", false,
                    List.of("&7Browse every public player warp on Evergreen.", "", "&#7db597Click here &fto browse!")));
        } else {
            inv.setItem(53, TextUtil.makeIcon(Material.ENDER_PEARL, "&#48ab76My Warps", false,
                    List.of("&7View and manage your own warps.", "", "&#7db597Click here &fto open!")));
        }

        player.openInventory(inv);
    }

    // ---- Warp Item Builder (1:1 Details) ----

    private ItemStack buildWarpItem(Player viewer, PlayerWarp warp, boolean showSponsorDetails, boolean isDailySpotlight) {
        ItemStack stack = warps.resolveBaseIcon(warp);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) return stack;

        StringBuilder title = new StringBuilder();
        if (showSponsorDetails && warp.isSponsorActive()) {
            title.append("&e★ ");
        } else if (isDailySpotlight) {
            title.append("&#7db597✦ ");
        }
        title.append("&#48ab76").append(warp.getName());
        if (warp.isLocked()) title.append(" &c[Locked]");
        else if (warp.hasPassword()) title.append(" &e[Password]");
        else if (warp.isWhitelistEnabled()) title.append(" &b[Whitelist]");

        meta.displayName(TextUtil.color(title.toString()));

        List<String> lore = new ArrayList<>();
        if (showSponsorDetails && warp.isSponsorActive()) {
            long remSec = Math.max(0L, (warp.getSponsorExpiresAt() - System.currentTimeMillis()) / 1000L);
            lore.add("&eSponsored Warp &8• &7Available in &#7db597" + TextUtil.formatDuration(remSec));
            if (warp.getSponsorMessage() != null && !warp.getSponsorMessage().isBlank()) {
                lore.addAll(TextUtil.wrapLines(warp.getSponsorMessage(), 38, "&f"));
            }
            lore.add("");
        } else if (isDailySpotlight) {
            lore.add("&#7db597Daily Featured Warp");
            lore.add("");
        }

        if (warp.isBanned(viewer.getUniqueId()) && !warp.isOwner(viewer.getUniqueId())) {
            lore.add("&cYou are banned from this warp.");
            lore.add("");
        }

        if (warp.getRatingCount() > 0) {
            lore.add(String.format(Locale.US, "&7Rating: &e%.1f/5★ &8(%d ratings)", warp.getAverageRating(), warp.getRatingCount()));
        } else {
            lore.add("&7Rating: &8No ratings yet");
        }
        lore.add("&7Monthly Visits: &#7db597" + String.format(Locale.US, "%,d", warp.getMonthlyVisits()));
        lore.add("&7Total Visits: &f" + String.format(Locale.US, "%,d", warp.getVisits()));
        lore.add("&7Owner: &f" + warp.getOwnerName());
        lore.add("&7Category: &#7db597" + warp.getCategory().getDisplayName());
        lore.add(String.format(Locale.US, "&7Location: &f%s, %d, %d, %d",
                TextUtil.prettyWorld(warp.getWorld()),
                (int) Math.floor(warp.getX()),
                (int) Math.floor(warp.getY()),
                (int) Math.floor(warp.getZ())));

        if (warp.getCreatedAt() > 0) {
            lore.add("&7Created: &f" + DATE_FMT.format(Instant.ofEpochMilli(warp.getCreatedAt())));
        }

        if (plugin.getConfig().getBoolean("general.allow-warp-cost", false) && warp.getCost() > 0) {
            lore.add("&7Entry Fee: &#48ab76" + plugin.getHooks().formatMoney(warp.getCost()));
        }

        if (warp.getDescription() != null && !warp.getDescription().isBlank()) {
            lore.add("");
            lore.addAll(TextUtil.wrapLines(warp.getDescription(), 38, "&f"));
        }

        lore.add("");
        lore.add("&#7db597Left-Click &fto teleport");
        if (warps.canManage(viewer, warp)) {
            lore.add("&#7db597Right-Click &fto manage warp");
        } else {
            lore.add("&#7db597Right-Click &fto rate / favourite");
        }
        boolean isFav = warp.isFavouritedBy(viewer.getUniqueId());
        lore.add("&#7db597Shift-Left &fto " + (isFav ? "remove from favourites" : "add to favourites"));

        if (showSponsorDetails && warp.isSponsorActive() && warps.isSponsorAdmin(viewer)) {
            lore.add("&cShift-Right &7to cancel sponsor (admin refund)");
        }

        meta.lore(TextUtil.lore(lore));
        if (showSponsorDetails && warp.isSponsorActive()) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        stack.setItemMeta(meta);
        return stack;
    }

    private void fillHubBackdrop(Inventory inv) {
        ItemStack greenPane = makePane(Material.GREEN_STAINED_GLASS_PANE);
        ItemStack grayPane = makePane(Material.GRAY_STAINED_GLASS_PANE);
        for (int i = 0; i < 54; i++) {
            int row = i / 9;
            int col = i % 9;
            boolean isBorder = row == 0 || row == 5 || col == 0 || col == 8;
            inv.setItem(i, isBorder ? greenPane : grayPane);
        }
    }

    private static ItemStack makePane(Material mat) {
        ItemStack pane = new ItemStack(mat);
        ItemMeta meta = pane.getItemMeta();
        if (meta != null) {
            meta.displayName(TextUtil.color(" "));
            meta.setHideTooltip(true);
            pane.setItemMeta(meta);
        }
        return pane;
    }

    // ---- Click Handling ----

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof WarpGuiHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof WarpGuiHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClickedInventory() == null || event.getClickedInventory() != event.getView().getTopInventory()) return;

        int slot = event.getSlot();
        ClickType click = event.getClick();

        PlayerWarp clickedWarp = holder.getWarpSlots().get(slot);
        if (clickedWarp != null) {
            playClick(player);
            // Re-validate warp still exists (guards against concurrent delete while GUI was open)
            PlayerWarp liveWarp = warps.getWarpById(clickedWarp.getId()).orElse(null);
            if (liveWarp == null) {
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp &#7db597" + clickedWarp.getName() + " &fno longer exists."));
                reopen(player, holder);
                return;
            }
            // Admin Shift+Right-Click on sponsored warp in Hub -> cancel sponsor with refund
            if (holder.getScreen() == WarpGuiHolder.Screen.HUB
                    && click == ClickType.SHIFT_RIGHT
                    && liveWarp.isSponsorActive()
                    && warps.isSponsorAdmin(player)) {
                WarpManager.ActionResult r = warps.cancelSponsorWithRefund(player, liveWarp);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + r.message()));
                openHub(player);
                return;
            }
            if (click.isShiftClick()) {
                boolean added = warps.toggleFavourite(player, liveWarp);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (added
                        ? "Added &#48ab76" + liveWarp.getName() + " &fto your favourites!"
                        : "Removed &#48ab76" + liveWarp.getName() + " &ffrom your favourites.")));
                reopen(player, holder);
                return;
            }
            if (click.isRightClick()) {
                player.closeInventory();
                if (warps.canManage(player, liveWarp)) {
                    plugin.getDialogManager().openManageWarp(player, liveWarp);
                } else {
                    plugin.getDialogManager().openRateWarp(player, liveWarp);
                }
                return;
            }
            player.closeInventory();
            warps.teleportPlayer(player, liveWarp);
            return;
        }

        if (holder.getScreen() == WarpGuiHolder.Screen.HUB) {
            handleHubClick(player, holder, slot);
        } else {
            handleBrowserClick(player, holder, slot, click);
        }
    }

    private void handleHubClick(Player player, WarpGuiHolder holder, int slot) {
        if (slot == 0) {
            playClick(player);
            player.closeInventory();
            return;
        }
        for (WarpCategory cat : WarpCategory.values()) {
            if (cat.getHubSlot() == slot) {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.CATEGORY, cat, WarpSort.MONTHLY_VISITS, null, 0);
                return;
            }
        }
        if (slot == 4) {
            playClick(player);
            openBrowser(player, WarpGuiHolder.Screen.ALL, null, WarpSort.MONTHLY_VISITS, null, 0);
            return;
        }
        if (slot == 8) {
            playClick(player);
            player.closeInventory();
            teleportRandomWarp(player);
            return;
        }

        Integer sponsorSlot = holder.getEmptySponsorSlots().get(slot);
        if (sponsorSlot != null) {
            playClick(player);
            player.closeInventory();
            plugin.getDialogManager().openSponsorPicker(player, sponsorSlot);
            return;
        }

        String cmd = holder.getShortcutCommands().get(slot);
        if (cmd != null) {
            playClick(player);
            player.closeInventory();
            player.performCommand(cmd);
            return;
        }

        switch (slot) {
            case 45 -> {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.MY_WARPS, null, WarpSort.ALPHABETICAL, null, 0);
            }
            case 48 -> {
                playClick(player);
                player.closeInventory();
                plugin.getDialogManager().openSearchDialog(player, null);
            }
            case 49 -> {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.FAVOURITES, null, WarpSort.MONTHLY_VISITS, null, 0);
            }
            case 50 -> {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.HISTORY, null, WarpSort.MONTHLY_VISITS, null, 0);
            }
        }
    }

    private void handleBrowserClick(Player player, WarpGuiHolder holder, int slot, ClickType click) {
        switch (slot) {
            case 45 -> {
                playClick(player);
                openHub(player);
            }
            case 46 -> {
                if (holder.getScreen() == WarpGuiHolder.Screen.PLAYER_WARPS) return;
                playClick(player);
                if (click.isRightClick() && holder.getSearchQuery() != null) {
                    openBrowser(player, holder.getCategory() != null ? WarpGuiHolder.Screen.CATEGORY : WarpGuiHolder.Screen.ALL,
                            holder.getCategory(), holder.getSort(), null, 0);
                } else {
                    player.closeInventory();
                    plugin.getDialogManager().openSearchDialog(player, holder.getCategory());
                }
            }
            case 48 -> {
                if (holder.getPage() > 0) {
                    playClick(player);
                    if (holder.getScreen() == WarpGuiHolder.Screen.PLAYER_WARPS && holder.getViewOwnerUuid() != null) {
                        openPlayerWarps(player, holder.getViewOwnerUuid(), holder.getViewOwnerName(), holder.getSort(), holder.getPage() - 1);
                    } else {
                        openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort(),
                                holder.getSearchQuery(), holder.getPage() - 1);
                    }
                }
            }
            case 49 -> {
                playClick(player);
                player.closeInventory();
            }
            case 50 -> {
                if (holder.getPage() + 1 < holder.getTotalPages()) {
                    playClick(player);
                    if (holder.getScreen() == WarpGuiHolder.Screen.PLAYER_WARPS && holder.getViewOwnerUuid() != null) {
                        openPlayerWarps(player, holder.getViewOwnerUuid(), holder.getViewOwnerName(), holder.getSort(), holder.getPage() + 1);
                    } else {
                        openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort(),
                                holder.getSearchQuery(), holder.getPage() + 1);
                    }
                }
            }
            case 52 -> {
                if (holder.getScreen() != WarpGuiHolder.Screen.HISTORY) {
                    playClick(player);
                    if (holder.getScreen() == WarpGuiHolder.Screen.PLAYER_WARPS && holder.getViewOwnerUuid() != null) {
                        openPlayerWarps(player, holder.getViewOwnerUuid(), holder.getViewOwnerName(), holder.getSort().next(), 0);
                    } else {
                        openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort().next(),
                                holder.getSearchQuery(), 0);
                    }
                }
            }
            case 53 -> {
                playClick(player);
                if (holder.getScreen() == WarpGuiHolder.Screen.MY_WARPS) {
                    openBrowser(player, WarpGuiHolder.Screen.ALL, null, WarpSort.MONTHLY_VISITS, null, 0);
                } else {
                    openBrowser(player, WarpGuiHolder.Screen.MY_WARPS, null, WarpSort.ALPHABETICAL, null, 0);
                }
            }
        }
    }

    public void teleportRandomWarp(Player player) {
        List<PlayerWarp> eligible = new ArrayList<>();
        for (PlayerWarp w : warps.getAllWarps()) {
            if (w.isLocked() || w.hasPassword() || w.isWhitelistEnabled()) continue;
            if (w.isBanned(player.getUniqueId()) && !warps.hasAdminBypass(player)) continue;
            eligible.add(w);
        }
        if (eligible.isEmpty()) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "No public warps available right now."));
            return;
        }
        PlayerWarp pick = eligible.get(ThreadLocalRandom.current().nextInt(eligible.size()));
        warps.teleportPlayer(player, pick);
    }

    private void reopen(Player player, WarpGuiHolder holder) {
        if (holder.getScreen() == WarpGuiHolder.Screen.HUB) {
            openHub(player);
        } else if (holder.getScreen() == WarpGuiHolder.Screen.PLAYER_WARPS && holder.getViewOwnerUuid() != null) {
            openPlayerWarps(player, holder.getViewOwnerUuid(), holder.getViewOwnerName(), holder.getSort(), holder.getPage());
        } else {
            openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort(),
                    holder.getSearchQuery(), holder.getPage());
        }
    }

    private void playClick(Player player) {
        if (plugin.getHooks().shouldPlayMenuSound(player)) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.35f, 1.2f);
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
