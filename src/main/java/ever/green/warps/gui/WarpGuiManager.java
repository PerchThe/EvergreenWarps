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
        inv.setItem(0, TextUtil.makeIcon(Material.RED_STAINED_GLASS_PANE, "&8« &cClose", false,
                List.of("&fClick here to close this menu.")));

        for (WarpCategory cat : WarpCategory.values()) {
            int count = warps.getWarpsByCategory(cat).size();
            inv.setItem(cat.getHubSlot(), TextUtil.makeIcon(
                    cat.getIcon(),
                    "&8» &#48ab76" + cat.getDisplayName(),
                    false,
                    List.of(
                            "&f" + cat.getDescription(),
                            "&f",
                            "&fWarps: &#7db597" + count,
                            "&f",
                            "&#7db597Click here &fto browse!"
                    )
            ));
        }

        inv.setItem(4, TextUtil.makeIcon(
                Material.COMPASS,
                "&8» &#48ab76All Player Warps",
                true,
                List.of(
                        "&fBrowse every public player warp on Evergreen!",
                        "&f",
                        "&fTotal Warps: &#7db597" + warps.getPublicWarpCount(),
                        "&f",
                        "&#7db597Click here &fto view all warps!"
                )
        ));

        inv.setItem(8, TextUtil.makeIcon(
                Material.ENDER_PEARL,
                "&8» &#48ab76Random Warp &8(&f/" + plugin.getBaseCommand() + " rtp&8)",
                false,
                List.of(
                        "&fFeeling adventurous? Teleport to a",
                        "&frandom public player warp!",
                        "&f",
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
                        "&8» &#7db597Sponsor Slot #" + cfg.slot(),
                        false,
                        List.of(
                                "&fFeature your warp right at the top of &#48ab76/" + plugin.getBaseCommand() + "&f!",
                                "&f",
                                "&fPrice: &#48ab76" + plugin.getHooks().formatMoney(cfg.price()),
                                "&fDuration: &#7db597" + TextUtil.formatDuration(cfg.durationSeconds()),
                                "&f",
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
            try {
                meta.setPlayerProfile(player.getPlayerProfile());
            } catch (Throwable t) {
                meta.setOwningPlayer(player);
            }
            meta.displayName(TextUtil.color("&8» &#48ab76My Warps"));
            meta.lore(TextUtil.lore(
                    "&fView and manage the warps you own.",
                    "&f",
                    "&fOwned: &#7db597" + ownedCount + " &8/ &#7db597" + limitText,
                    "&f",
                    "&#7db597Click here &fto manage your warps!"
            ));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            myWarpsHead.setItemMeta(meta);
        }
        inv.setItem(45, myWarpsHead);

        inv.setItem(48, TextUtil.makeIcon(
                Material.OAK_SIGN,
                "&8» &#48ab76Search Warps",
                false,
                List.of(
                        "&fSearch by warp name, owner,",
                        "&fdescription, or category.",
                        "&f",
                        "&#7db597Click here &fto search!"
                )
        ));

        long favCount = warps.getAllWarps().stream().filter(w -> w.isFavouritedBy(player.getUniqueId())).count();
        inv.setItem(49, TextUtil.makeIcon(
                Material.ENCHANTED_GOLDEN_APPLE,
                "&8» &#48ab76Favourite Warps",
                false,
                List.of(
                        "&fQuick access to warps you've starred.",
                        "&f",
                        "&fFavourites: &#7db597" + favCount,
                        "&f",
                        "&#7db597Click here &fto open favourites!"
                )
        ));

        int historyCount = warps.getRecentHistory(player.getUniqueId()).size();
        inv.setItem(50, TextUtil.makeIcon(
                Material.CLOCK,
                "&8» &#48ab76Visited History",
                false,
                List.of(
                        "&fJump back to warps you recently visited.",
                        "&f",
                        "&fRecent Warps: &#7db597" + historyCount,
                        "&f",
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
                if (!name.startsWith("&8»")) name = "&8» " + name;
                String loreLine = shortcuts.getString(key + ".lore", "&fClick to teleport!");
                Material mat = Material.matchMaterial(shortcuts.getString(key + ".material", "COMPASS"));
                String cmd = shortcuts.getString(key + ".command", "");
                inv.setItem(slot, TextUtil.makeIcon(mat, name, false, List.of(
                        loreLine, "&f", "&#7db597Click here &fto teleport!"
                )));
                if (!cmd.isBlank()) holder.getShortcutCommands().put(slot, cmd);
            }
        }

        inv.setItem(53, TextUtil.makeIcon(
                Material.OAK_HANGING_SIGN,
                "&8» &#48ab76Create a Warp",
                false,
                List.of(
                        "&fCreate a warp right where you are standing!",
                        "&f",
                        "&fYour limit: &#7db597" + ownedCount + " &8/ &#7db597" + limitText,
                        "&f",
                        "&#7db597Click here &fto create a warp!"
                )
        ));

        player.openInventory(inv);
    }

    public void openPlayerWarps(Player viewer, java.util.UUID ownerUuid, String ownerName, WarpSort sort, int page) {
        if (viewer.getUniqueId().equals(ownerUuid)) {
            openBrowser(viewer, WarpGuiHolder.Screen.MY_WARPS, null, sort != null ? sort : warps.getPlayerSort(viewer.getUniqueId()), null, page);
            return;
        }
        WarpSort effectiveSort = sort != null ? sort : warps.getPlayerSort(viewer.getUniqueId());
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

        fillBrowserNavBackdrop(inv);

        int start = safePage * BROWSER_PAGE_SIZE;
        if (list.isEmpty()) {
            inv.setItem(22, TextUtil.makeIcon(Material.DEAD_BUSH, "&8» &#7db597No Warps Found", false,
                    List.of("&f" + ownerName + " has no public warps right now.")));
        } else {
            for (int i = 0; i < BROWSER_PAGE_SIZE && (start + i) < list.size(); i++) {
                PlayerWarp w = list.get(start + i);
                inv.setItem(i, buildWarpItem(viewer, w, false, false));
                holder.getWarpSlots().put(i, w);
            }
        }

        inv.setItem(45, TextUtil.makeIcon(Material.BOOK, "&8« &#7db597Back to Hub", false,
                List.of("&fReturn to the main Player Warps menu.")));
        if (safePage > 0) {
            inv.setItem(48, TextUtil.makeIcon(Material.ARROW, "&8« &#7db597Previous Page", false,
                    List.of("&fGo to page &#48ab76" + safePage + "&f.")));
        }
        inv.setItem(49, TextUtil.makeIcon(Material.RED_STAINED_GLASS_PANE, "&8« &cClose", false,
                List.of("&fClose the warps menu.")));
        if (safePage + 1 < totalPages) {
            inv.setItem(50, TextUtil.makeIcon(Material.ARROW, "&#7db597Next Page &8»", false,
                    List.of("&fGo to page &#48ab76" + (safePage + 2) + "&f.")));
        }
        if (totalPages > 1) {
            inv.setItem(51, TextUtil.makeIcon(Material.PAPER, "&8» &#7db597Page &f" + (safePage + 1) + "&8/&f" + totalPages, false,
                    List.of("&fJump directly to any page.", "&f", "&#7db597Click here &fto jump to a page!")));
        }
        inv.setItem(52, TextUtil.makeIcon(Material.HOPPER, "&8» &#48ab76Sort: &#7db597" + effectiveSort.getLabel(), false,
                List.of(
                        "&fCurrent: &#48ab76" + effectiveSort.getLabel(),
                        "&fNext: &#7db597" + effectiveSort.next().getLabel(),
                        "&f",
                        "&#7db597Left Click &fto cycle sort",
                        "&#7db597Right Click &fto pick sort"
                )));
        inv.setItem(53, TextUtil.makeIcon(Material.ENDER_PEARL, "&8» &#48ab76My Warps", false,
                List.of("&fView and manage your own warps.")));

        viewer.openInventory(inv);
    }

    // ---- Paginated Browser Menu (45 warps/page, 1:1 capacity) ----

    public void openBrowser(Player player, WarpGuiHolder.Screen screen, WarpCategory category,
                            WarpSort sort, String searchQuery, int page) {
        openBrowser(player, screen, category, sort, WarpGuiHolder.WarpFilter.ALL, searchQuery, page);
    }

    public void openBrowser(Player player, WarpGuiHolder.Screen screen, WarpCategory category,
                            WarpSort sort, WarpGuiHolder.WarpFilter filter, String searchQuery, int page) {
        WarpSort effectiveSort = sort != null ? sort : warps.getPlayerSort(player.getUniqueId());
        WarpGuiHolder.WarpFilter effectiveFilter = (filter != null && supportsFilter(screen))
                ? filter : WarpGuiHolder.WarpFilter.ALL;
        List<PlayerWarp> list = switch (screen) {
            case ALL -> warps.queryWarps(null, null, null, null, effectiveSort, player, effectiveFilter);
            case CATEGORY -> warps.queryWarps(category, null, null, null, effectiveSort, player, effectiveFilter);
            case MY_WARPS -> warps.queryWarps(null, null, player.getUniqueId(), null, effectiveSort);
            case FAVOURITES -> warps.queryWarps(null, null, null, player.getUniqueId(), effectiveSort, player, effectiveFilter);
            case SEARCH -> warps.queryWarps(category, searchQuery, null, null, effectiveSort, player, effectiveFilter);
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

        WarpGuiHolder holder = new WarpGuiHolder(screen, category, effectiveSort, effectiveFilter, searchQuery, safePage, totalPages);
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.centerGuiTitle(title));
        holder.setInventory(inv);

        // Evergreen Guide-themed bottom navigation bar (green & white stained glass)
        fillBrowserNavBackdrop(inv);

        int start = safePage * BROWSER_PAGE_SIZE;
        if (list.isEmpty()) {
            inv.setItem(22, TextUtil.makeIcon(
                    Material.DEAD_BUSH,
                    "&8» &#7db597No Warps Found",
                    false,
                    List.of(
                            "&fThere are no warps matching this view yet.",
                            "&f",
                            screen == WarpGuiHolder.Screen.MY_WARPS
                                    ? "&fCreate one with &#48ab76/" + plugin.getBaseCommand() + " set <name>&f!"
                                    : "&fTry another category or search term."
                    )
            ));
        } else {
            for (int i = 0; i < BROWSER_PAGE_SIZE && (start + i) < list.size(); i++) {
                PlayerWarp w = list.get(start + i);
                inv.setItem(i, buildWarpItem(player, w, false, false));
                holder.getWarpSlots().put(i, w);
            }
        }

        // Bottom controls (Evergreen Guide-themed)
        inv.setItem(45, TextUtil.makeIcon(Material.BOOK, "&8« &#7db597Back to Hub", false,
                List.of("&fReturn to the main Player Warps menu.")));

        List<String> searchLore = new ArrayList<>();
        if (searchQuery != null && !searchQuery.isBlank()) {
            searchLore.add("&fActive filter: &#48ab76" + searchQuery);
            searchLore.add("&f");
            searchLore.add("&#7db597Left Click &fto search again");
            searchLore.add("&#7db597Right Click &fto clear filter");
        } else {
            searchLore.add("&fFilter warps by name, owner, or description.");
            searchLore.add("&f");
            searchLore.add("&#7db597Click here &fto search!");
        }
        inv.setItem(46, TextUtil.makeIcon(Material.OAK_SIGN, "&8» &#48ab76Search", false, searchLore));

        if (screen == WarpGuiHolder.Screen.MY_WARPS) {
            int owned = warps.getWarpsByOwner(player.getUniqueId()).size();
            int lim = warps.getWarpLimit(player);
            String limStr = lim == Integer.MAX_VALUE ? "∞" : String.valueOf(lim);
            inv.setItem(47, TextUtil.makeIcon(Material.EMERALD, "&8» &#48ab76Create Warp Here", true,
                    List.of(
                            "&fCreate a new warp right where you stand",
                            "&fwith name, category, and description.",
                            "&f",
                            "&fSlots Used: &#7db597" + owned + " &8/ &#7db597" + limStr,
                            "&f",
                            "&#7db597Click here &fto create!"
                    )));
        } else if (supportsFilter(screen)) {
            boolean active = effectiveFilter != WarpGuiHolder.WarpFilter.ALL;
            Material filterMat = switch (effectiveFilter) {
                case STOCKED_SHOPS -> Material.CHEST;
                case ONLINE_OWNERS -> Material.EMERALD;
                default -> Material.SPYGLASS;
            };
            List<String> filterLore = new ArrayList<>();
            filterLore.add("&fFilter visible warps:");
            for (WarpGuiHolder.WarpFilter f : WarpGuiHolder.WarpFilter.values()) {
                filterLore.add(f == effectiveFilter ? "&#48ab76» &f" + f.getLabel() : "&8  " + f.getLabel());
            }
            filterLore.add("&f");
            filterLore.add("&#7db597Left Click &fto cycle filter");
            if (active) {
                filterLore.add("&#7db597Right Click &fto reset filter");
            }
            inv.setItem(47, TextUtil.makeIcon(filterMat,
                    "&8» &#48ab76Filter: " + (active ? "&f" : "&#7db597") + effectiveFilter.getLabel(),
                    active, filterLore));
        }

        if (safePage > 0) {
            inv.setItem(48, TextUtil.makeIcon(Material.ARROW, "&8« &#7db597Previous Page", false,
                    List.of("&fGo to page &#48ab76" + safePage + "&f.")));
        }

        inv.setItem(49, TextUtil.makeIcon(Material.RED_STAINED_GLASS_PANE, "&8« &cClose", false,
                List.of("&fClose the warps menu.")));

        if (safePage + 1 < totalPages) {
            inv.setItem(50, TextUtil.makeIcon(Material.ARROW, "&#7db597Next Page &8»", false,
                    List.of("&fGo to page &#48ab76" + (safePage + 2) + "&f.")));
        }

        if (totalPages > 1) {
            inv.setItem(51, TextUtil.makeIcon(Material.PAPER, "&8» &#7db597Page &f" + (safePage + 1) + "&8/&f" + totalPages, false,
                    List.of("&fJump directly to any page.", "&f", "&#7db597Click here &fto jump to a page!")));
        }

        if (screen != WarpGuiHolder.Screen.HISTORY) {
            inv.setItem(52, TextUtil.makeIcon(Material.HOPPER, "&8» &#48ab76Sort: &#7db597" + effectiveSort.getLabel(), false,
                    List.of(
                            "&fCurrent: &#48ab76" + effectiveSort.getLabel(),
                            "&fNext: &#7db597" + effectiveSort.next().getLabel(),
                            "&7(Saved automatically across menus)",
                            "&f",
                            "&#7db597Left Click &fto cycle sort",
                            "&#7db597Right Click &fto pick sort"
                    )));
        }

        if (screen == WarpGuiHolder.Screen.MY_WARPS) {
            inv.setItem(53, TextUtil.makeIcon(Material.COMPASS, "&8» &#48ab76All Warps", false,
                    List.of("&fBrowse every public player warp on Evergreen.", "&f", "&#7db597Click here &fto browse!")));
        } else {
            inv.setItem(53, TextUtil.makeIcon(Material.ENDER_PEARL, "&8» &#48ab76My Warps", false,
                    List.of("&fView and manage your own warps.", "&f", "&#7db597Click here &fto open!")));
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
        int stockedShops = warps.getStockedShopCount(warp.getId());
        if (warp.getCategory() == WarpCategory.SHOPS || stockedShops > 0) {
            lore.add("&7Stocked Shops: " + (stockedShops > 0 ? "&#48ab76" + stockedShops : "&8None"));
        }
        boolean ownerOnline = plugin.getHooks().isPlayerVisibleOnline(viewer, warp.getOwnerUuid());
        lore.add("&7Owner: &f" + warp.getOwnerName() + (ownerOnline ? " &#48ab76● Online" : ""));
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
        lore.add("&#7db597Left Click &fto teleport");
        if (warps.canManage(viewer, warp)) {
            lore.add("&#7db597Right Click &fto manage warp");
        } else {
            lore.add("&#7db597Right Click &fto rate / favourite");
        }
        boolean isFav = warp.isFavouritedBy(viewer.getUniqueId());
        lore.add("&#7db597Shift Left &fto " + (isFav ? "remove from favourites" : "add to favourites"));

        if (showSponsorDetails && warp.isSponsorActive() && (warp.isOwner(viewer.getUniqueId()) || warps.isSponsorAdmin(viewer) || warps.hasAdminBypass(viewer))) {
            lore.add("&cShift Right &fto remove sponsor (no refund)");
        }

        meta.lore(TextUtil.loreWithSprites(lore));
        if (showSponsorDetails && warp.isSponsorActive()) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        stack.setItemMeta(meta);
        return stack;
    }

    /**
     * Evergreen Guide-themed frame: green corner panes + white inner accent panes + clean open breathing room.
     */
    private void fillHubBackdrop(Inventory inv) {
        ItemStack greenPane = makePane(Material.GREEN_STAINED_GLASS_PANE);
        ItemStack whitePane = makePane(Material.WHITE_STAINED_GLASS_PANE);
        int[] greenSlots = {1, 7, 9, 17, 36, 44};
        int[] whiteSlots = {10, 16, 18, 26, 27, 35, 37, 43};
        for (int s : greenSlots) inv.setItem(s, greenPane);
        for (int s : whiteSlots) inv.setItem(s, whitePane);
    }

    private void fillBrowserNavBackdrop(Inventory inv) {
        ItemStack greenPane = makePane(Material.GREEN_STAINED_GLASS_PANE);
        ItemStack whitePane = makePane(Material.WHITE_STAINED_GLASS_PANE);
        int[] greenSlots = {46, 47, 51, 52};
        int[] whiteSlots = {48, 50};
        for (int s : greenSlots) inv.setItem(s, greenPane);
        for (int s : whiteSlots) inv.setItem(s, whitePane);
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
            // Owner or Admin Shift+Right-Click on sponsored warp in Hub -> remove sponsor confirmation (no refund)
            if (holder.getScreen() == WarpGuiHolder.Screen.HUB
                    && click == ClickType.SHIFT_RIGHT
                    && liveWarp.isSponsorActive()
                    && (liveWarp.isOwner(player.getUniqueId()) || warps.isSponsorAdmin(player) || warps.hasAdminBypass(player))) {
                player.closeInventory();
                plugin.getDialogManager().openRemoveSponsorConfirm(player, liveWarp, () -> openHub(player));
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
                Runnable returnAction = () -> reopen(player, holder);
                if (warps.canManage(player, liveWarp)) {
                    plugin.getDialogManager().openManageWarp(player, liveWarp, returnAction);
                } else {
                    plugin.getDialogManager().openRateWarp(player, liveWarp, returnAction);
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
        WarpSort savedSort = warps.getPlayerSort(player.getUniqueId());
        for (WarpCategory cat : WarpCategory.values()) {
            if (cat.getHubSlot() == slot) {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.CATEGORY, cat, savedSort, null, 0);
                return;
            }
        }
        if (slot == 4) {
            playClick(player);
            openBrowser(player, WarpGuiHolder.Screen.ALL, null, savedSort, null, 0);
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
                openBrowser(player, WarpGuiHolder.Screen.MY_WARPS, null, savedSort, null, 0);
            }
            case 48 -> {
                playClick(player);
                player.closeInventory();
                plugin.getDialogManager().openSearchDialog(player, null);
            }
            case 49 -> {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.FAVOURITES, null, savedSort, null, 0);
            }
            case 50 -> {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.HISTORY, null, savedSort, null, 0);
            }
            case 53 -> {
                playClick(player);
                player.closeInventory();
                plugin.getDialogManager().openCreateWarpDialog(player, () -> openHub(player));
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
            case 47 -> {
                if (holder.getScreen() == WarpGuiHolder.Screen.MY_WARPS) {
                    playClick(player);
                    player.closeInventory();
                    plugin.getDialogManager().openCreateWarpDialog(player, () -> reopen(player, holder));
                } else if (supportsFilter(holder.getScreen())) {
                    playClick(player);
                    WarpGuiHolder.WarpFilter nextFilter = click.isRightClick()
                            ? WarpGuiHolder.WarpFilter.ALL
                            : holder.getFilter().next();
                    openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort(),
                            nextFilter, holder.getSearchQuery(), 0);
                }
            }
            case 48 -> {
                if (holder.getPage() > 0) {
                    playClick(player);
                    reopenWithPage(player, holder, holder.getPage() - 1);
                }
            }
            case 49 -> {
                playClick(player);
                player.closeInventory();
            }
            case 50 -> {
                if (holder.getPage() + 1 < holder.getTotalPages()) {
                    playClick(player);
                    reopenWithPage(player, holder, holder.getPage() + 1);
                }
            }
            case 51 -> {
                if (holder.getTotalPages() > 1) {
                    playClick(player);
                    player.closeInventory();
                    plugin.getDialogManager().openJumpToPageDialog(player, holder, null);
                }
            }
            case 52 -> {
                if (holder.getScreen() != WarpGuiHolder.Screen.HISTORY) {
                    playClick(player);
                    if (click.isRightClick()) {
                        player.closeInventory();
                        plugin.getDialogManager().openSortPickerDialog(player, holder);
                    } else {
                        WarpSort nextSort = holder.getSort().next();
                        warps.setPlayerSort(player, nextSort);
                        reopenWithSort(player, holder, nextSort);
                    }
                }
            }
            case 53 -> {
                playClick(player);
                WarpSort savedSort = warps.getPlayerSort(player.getUniqueId());
                if (holder.getScreen() == WarpGuiHolder.Screen.MY_WARPS) {
                    openBrowser(player, WarpGuiHolder.Screen.ALL, null, savedSort, null, 0);
                } else {
                    openBrowser(player, WarpGuiHolder.Screen.MY_WARPS, null, savedSort, null, 0);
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

    private static boolean supportsFilter(WarpGuiHolder.Screen screen) {
        return screen == WarpGuiHolder.Screen.ALL
                || screen == WarpGuiHolder.Screen.CATEGORY
                || screen == WarpGuiHolder.Screen.FAVOURITES
                || screen == WarpGuiHolder.Screen.SEARCH;
    }

    public void reopen(Player player, WarpGuiHolder holder) {
        if (holder.getScreen() == WarpGuiHolder.Screen.HUB) {
            openHub(player);
        } else if (holder.getScreen() == WarpGuiHolder.Screen.PLAYER_WARPS && holder.getViewOwnerUuid() != null) {
            openPlayerWarps(player, holder.getViewOwnerUuid(), holder.getViewOwnerName(), holder.getSort(), holder.getPage());
        } else {
            openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort(),
                    holder.getFilter(), holder.getSearchQuery(), holder.getPage());
        }
    }

    public void reopenWithPage(Player player, WarpGuiHolder holder, int page) {
        if (holder.getScreen() == WarpGuiHolder.Screen.PLAYER_WARPS && holder.getViewOwnerUuid() != null) {
            openPlayerWarps(player, holder.getViewOwnerUuid(), holder.getViewOwnerName(), holder.getSort(), page);
        } else {
            openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort(),
                    holder.getFilter(), holder.getSearchQuery(), page);
        }
    }

    public void reopenWithSort(Player player, WarpGuiHolder holder, WarpSort sort) {
        if (holder.getScreen() == WarpGuiHolder.Screen.PLAYER_WARPS && holder.getViewOwnerUuid() != null) {
            openPlayerWarps(player, holder.getViewOwnerUuid(), holder.getViewOwnerName(), sort, 0);
        } else {
            openBrowser(player, holder.getScreen(), holder.getCategory(), sort,
                    holder.getFilter(), holder.getSearchQuery(), 0);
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
