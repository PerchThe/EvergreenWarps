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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Evergreen-themed Chest GUIs for browsing warps, sponsors, categories, favourites, and history.
 */
public class WarpGuiManager implements Listener {

    private static final int[] CONTENT_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    };

    private final EvergreenWarpsPlugin plugin;
    private final WarpManager warps;

    public WarpGuiManager(EvergreenWarpsPlugin plugin, WarpManager warps) {
        this.plugin = plugin;
        this.warps = warps;
    }

    // ---- Hub Menu (/w) ----

    public void openHub(Player player) {
        WarpGuiHolder holder = new WarpGuiHolder(WarpGuiHolder.Screen.HUB, null, WarpSort.VISITS, null, 0, 1);
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.color("&8• &#48ab76Player Warps &8•"));
        holder.setInventory(inv);

        fillEvergreenBorder(inv, true);

        // Top category bar (Row 0: slots 2, 3, 4, 5, 6)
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

        // Slot 4: All Warps
        inv.setItem(4, TextUtil.makeIcon(
                Material.COMPASS,
                "&#48ab76All Player Warps",
                true,
                List.of(
                        "&7Browse every player warp on Evergreen!",
                        "",
                        "&7Total Warps: &#7db597" + warps.getAllWarps().size(),
                        "",
                        "&#7db597Click here &fto view all warps!"
                )
        ));

        // Row 2: 7 Sponsor Slots
        Map<Integer, PlayerWarp> activeSponsors = warps.getActiveSponsors();
        for (WarpManager.SponsorSlotConfig cfg : warps.getSponsorSlotConfigs().values()) {
            int guiSlot = cfg.guiSlot();
            if (guiSlot < 0 || guiSlot >= 54) continue;
            PlayerWarp sponsored = activeSponsors.get(cfg.slot());
            if (sponsored != null) {
                inv.setItem(guiSlot, buildWarpItem(player, sponsored, true));
                holder.getWarpSlots().put(guiSlot, sponsored);
            } else {
                inv.setItem(guiSlot, TextUtil.makeIcon(
                        Material.EMERALD,
                        "&#7db597Sponsor Slot #" + cfg.slot(),
                        false,
                        List.of(
                                "&7Feature your warp right at the top of &f/w&7!",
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

        // Row 3 (slots 29..33): Personal & Discovery Tools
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
        inv.setItem(29, myWarpsHead);

        long favCount = warps.getAllWarps().stream().filter(w -> w.isFavouritedBy(player.getUniqueId())).count();
        inv.setItem(30, TextUtil.makeIcon(
                Material.NETHER_STAR,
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

        inv.setItem(31, TextUtil.makeIcon(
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

        int historyCount = warps.getRecentHistory(player.getUniqueId()).size();
        inv.setItem(32, TextUtil.makeIcon(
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

        inv.setItem(33, TextUtil.makeIcon(
                Material.ENDER_PEARL,
                "&#48ab76Random Warp",
                false,
                List.of(
                        "&7Feeling adventurous? Teleport to a",
                        "&7random public player warp!",
                        "",
                        "&#7db597Click here &fto teleport!"
                )
        ));

        // Bottom Row (45..53): Server Shortcuts + Close + Help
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

        inv.setItem(49, TextUtil.makeIcon(Material.BARRIER, "&cClose", false, List.of("&7Close the warps menu.")));

        inv.setItem(53, TextUtil.makeIcon(
                Material.OAK_HANGING_SIGN,
                "&#7db597How to Create a Warp",
                false,
                List.of(
                        "&7Stand where you want players to arrive",
                        "&7and run &#48ab76/w set <name>&7!",
                        "",
                        "&7Customize it anytime with &#48ab76/w manage <name>&7.",
                        "&7Your limit: &#7db597" + ownedCount + " &8/ &#7db597" + limitText
                )
        ));

        player.openInventory(inv);
    }

    // ---- Paginated Browser Menu ----

    public void openBrowser(Player player, WarpGuiHolder.Screen screen, WarpCategory category,
                            WarpSort sort, String searchQuery, int page) {
        List<PlayerWarp> list = switch (screen) {
            case ALL -> warps.queryWarps(null, null, null, null, sort);
            case CATEGORY -> warps.queryWarps(category, null, null, null, sort);
            case MY_WARPS -> warps.queryWarps(null, null, player.getUniqueId(), null, sort);
            case FAVOURITES -> warps.queryWarps(null, null, null, player.getUniqueId(), sort);
            case SEARCH -> warps.queryWarps(category, searchQuery, null, null, sort);
            case HISTORY -> warps.getRecentHistory(player.getUniqueId());
            default -> List.of();
        };

        int perPage = CONTENT_SLOTS.length;
        int totalPages = Math.max(1, (int) Math.ceil((double) list.size() / perPage));
        int safePage = Math.max(0, Math.min(page, totalPages - 1));

        String title = switch (screen) {
            case ALL -> "&8• &#48ab76All Warps &8•";
            case CATEGORY -> "&8• &#48ab76" + (category != null ? category.getDisplayName() : "Warps") + " &8•";
            case MY_WARPS -> "&8• &#48ab76My Warps &8•";
            case FAVOURITES -> "&8• &#48ab76Favourite Warps &8•";
            case HISTORY -> "&8• &#48ab76Visited History &8•";
            case SEARCH -> "&8• &#48ab76Search: &f" + truncate(searchQuery, 16) + " &8•";
            default -> "&8• &#48ab76Player Warps &8•";
        };

        WarpGuiHolder holder = new WarpGuiHolder(screen, category, sort, searchQuery, safePage, totalPages);
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.color(title));
        holder.setInventory(inv);

        fillEvergreenBorder(inv, false);

        int start = safePage * perPage;
        if (list.isEmpty()) {
            inv.setItem(22, TextUtil.makeIcon(
                    Material.DEAD_BUSH,
                    "&#7db597No Warps Found",
                    false,
                    List.of(
                            "&7There are no warps matching this view yet.",
                            "",
                            screen == WarpGuiHolder.Screen.MY_WARPS
                                    ? "&7Create one with &#48ab76/w set <name>&7!"
                                    : "&7Try another category or search term."
                    )
            ));
        } else {
            for (int i = 0; i < perPage && (start + i) < list.size(); i++) {
                PlayerWarp w = list.get(start + i);
                int slot = CONTENT_SLOTS[i];
                inv.setItem(slot, buildWarpItem(player, w, w.isSponsorActive()));
                holder.getWarpSlots().put(slot, w);
            }
        }

        // Bottom controls
        inv.setItem(45, TextUtil.makeIcon(Material.ARROW, "&#7db597Back to Hub", false,
                List.of("&7Return to the main Player Warps menu.")));

        if (safePage > 0) {
            inv.setItem(47, TextUtil.makeIcon(Material.SPECTRAL_ARROW, "&#48ab76Previous Page", false,
                    List.of("&7Go to page &f" + safePage + "&7.")));
        }

        if (screen != WarpGuiHolder.Screen.HISTORY) {
            inv.setItem(48, TextUtil.makeIcon(Material.HOPPER, "&#48ab76Sort: &#7db597" + sort.getLabel(), false,
                    List.of(
                            "&7Current order: &f" + sort.getLabel(),
                            "&7Next: &#7db597" + sort.next().getLabel(),
                            "",
                            "&#7db597Click here &fto change sort!"
                    )));
        }

        inv.setItem(49, TextUtil.makeIcon(Material.BARRIER, "&cClose", false,
                List.of("&7Close the warps menu.")));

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
        inv.setItem(50, TextUtil.makeIcon(Material.OAK_SIGN, "&#48ab76Search", false, searchLore));

        if (safePage + 1 < totalPages) {
            inv.setItem(51, TextUtil.makeIcon(Material.SPECTRAL_ARROW, "&#48ab76Next Page", false,
                    List.of("&7Go to page &f" + (safePage + 2) + "&7.")));
        }

        inv.setItem(53, TextUtil.makeIcon(Material.PAPER,
                "&#7db597Page " + (safePage + 1) + " / " + totalPages,
                false,
                List.of("&7Showing &f" + list.size() + " &7warps.")));

        player.openInventory(inv);
    }

    // ---- Item Builder ----

    private ItemStack buildWarpItem(Player viewer, PlayerWarp warp, boolean showSponsorDetails) {
        ItemStack stack = warps.resolveBaseIcon(warp);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) return stack;

        StringBuilder title = new StringBuilder();
        if (showSponsorDetails && warp.isSponsorActive()) {
            title.append("&e★ ");
        }
        title.append("&#48ab76").append(warp.getName());
        if (warp.isLocked()) title.append(" &c[Locked]");
        else if (warp.hasPassword()) title.append(" &e[Password]");
        else if (warp.isWhitelistEnabled()) title.append(" &b[Whitelist]");

        meta.displayName(TextUtil.color(title.toString()));

        List<String> lore = new ArrayList<>();
        if (showSponsorDetails && warp.isSponsorActive()) {
            long remSec = Math.max(0L, (warp.getSponsorExpiresAt() - System.currentTimeMillis()) / 1000L);
            lore.add("&eSponsored Warp &8• &7Ends in &#7db597" + TextUtil.formatDuration(remSec));
            if (warp.getSponsorMessage() != null && !warp.getSponsorMessage().isBlank()) {
                lore.addAll(TextUtil.wrapLines(warp.getSponsorMessage(), 38, "&f"));
            }
            lore.add("");
        }

        lore.add("&7Owner: &f" + warp.getOwnerName());
        lore.add("&7Category: &#7db597" + warp.getCategory().getDisplayName());
        lore.add("&7Visits: &f" + String.format(Locale.US, "%,d", warp.getVisits()));

        if (warp.getRatingCount() > 0) {
            lore.add(String.format(Locale.US, "&7Rating: &e★ %.1f &8(%d)", warp.getAverageRating(), warp.getRatingCount()));
        } else {
            lore.add("&7Rating: &8No ratings yet");
        }

        if (warp.getCost() > 0) {
            lore.add("&7Entry Fee: &#48ab76" + plugin.getHooks().formatMoney(warp.getCost()));
        }
        lore.add("&7World: &f" + TextUtil.prettyWorld(warp.getWorld()));

        if (warp.getDescription() != null && !warp.getDescription().isBlank()) {
            lore.add("");
            lore.addAll(TextUtil.wrapLines(warp.getDescription(), 38, "&7"));
        }

        lore.add("");
        lore.add("&#7db597Left-Click &fto teleport");
        if (warps.canManage(viewer, warp)) {
            lore.add("&#7db597Right-Click &fto manage warp");
        } else {
            lore.add("&#7db597Right-Click &fto rate warp");
        }
        boolean isFav = warp.isFavouritedBy(viewer.getUniqueId());
        lore.add("&#7db597Shift-Click &fto " + (isFav ? "remove from favourites" : "add to favourites"));

        meta.lore(TextUtil.lore(lore));
        if (showSponsorDetails && warp.isSponsorActive()) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        stack.setItemMeta(meta);
        return stack;
    }

    private void fillEvergreenBorder(Inventory inv, boolean fillInside) {
        ItemStack greenPane = makePane(Material.GREEN_STAINED_GLASS_PANE);
        ItemStack grayPane = makePane(Material.GRAY_STAINED_GLASS_PANE);

        if (fillInside) {
            for (int i = 0; i < 54; i++) {
                boolean isTopOrBottom = i < 9 || i >= 45;
                boolean isEdge = (i % 9 == 0) || (i % 9 == 8);
                inv.setItem(i, (isTopOrBottom || isEdge) ? greenPane : grayPane);
            }
        } else {
            for (int i = 0; i < 54; i++) {
                int row = i / 9;
                int col = i % 9;
                if (row == 0 || row == 5 || col == 0 || col == 8) {
                    inv.setItem(i, (row == 0 || row == 5) ? greenPane : grayPane);
                }
            }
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

        // Warp item click (both Hub sponsors & Browser grid)
        PlayerWarp clickedWarp = holder.getWarpSlots().get(slot);
        if (clickedWarp != null) {
            playClick(player);
            if (click.isShiftClick()) {
                boolean added = warps.toggleFavourite(player, clickedWarp);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + (added
                        ? "Added &#48ab76" + clickedWarp.getName() + " &fto your favourites!"
                        : "Removed &#48ab76" + clickedWarp.getName() + " &ffrom your favourites.")));
                reopen(player, holder);
                return;
            }
            if (click.isRightClick()) {
                player.closeInventory();
                if (warps.canManage(player, clickedWarp)) {
                    plugin.getDialogManager().openManageWarp(player, clickedWarp);
                } else {
                    plugin.getDialogManager().openRateWarp(player, clickedWarp);
                }
                return;
            }
            player.closeInventory();
            warps.teleportPlayer(player, clickedWarp);
            return;
        }

        if (holder.getScreen() == WarpGuiHolder.Screen.HUB) {
            handleHubClick(player, holder, slot);
        } else {
            handleBrowserClick(player, holder, slot, click);
        }
    }

    private void handleHubClick(Player player, WarpGuiHolder holder, int slot) {
        // Categories
        for (WarpCategory cat : WarpCategory.values()) {
            if (cat.getHubSlot() == slot) {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.CATEGORY, cat, WarpSort.VISITS, null, 0);
                return;
            }
        }
        if (slot == 4) {
            playClick(player);
            openBrowser(player, WarpGuiHolder.Screen.ALL, null, WarpSort.VISITS, null, 0);
            return;
        }

        // Empty sponsor slot
        Integer sponsorSlot = holder.getEmptySponsorSlots().get(slot);
        if (sponsorSlot != null) {
            playClick(player);
            player.closeInventory();
            plugin.getDialogManager().openSponsorPicker(player, sponsorSlot);
            return;
        }

        // Shortcuts
        String cmd = holder.getShortcutCommands().get(slot);
        if (cmd != null) {
            playClick(player);
            player.closeInventory();
            player.performCommand(cmd);
            return;
        }

        switch (slot) {
            case 29 -> {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.MY_WARPS, null, WarpSort.ALPHABETICAL, null, 0);
            }
            case 30 -> {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.FAVOURITES, null, WarpSort.VISITS, null, 0);
            }
            case 31 -> {
                playClick(player);
                player.closeInventory();
                plugin.getDialogManager().openSearchDialog(player, null);
            }
            case 32 -> {
                playClick(player);
                openBrowser(player, WarpGuiHolder.Screen.HISTORY, null, WarpSort.VISITS, null, 0);
            }
            case 33 -> {
                playClick(player);
                player.closeInventory();
                teleportRandomWarp(player);
            }
            case 49 -> {
                playClick(player);
                player.closeInventory();
            }
        }
    }

    private void handleBrowserClick(Player player, WarpGuiHolder holder, int slot, ClickType click) {
        switch (slot) {
            case 45 -> {
                playClick(player);
                openHub(player);
            }
            case 47 -> {
                if (holder.getPage() > 0) {
                    playClick(player);
                    openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort(),
                            holder.getSearchQuery(), holder.getPage() - 1);
                }
            }
            case 48 -> {
                if (holder.getScreen() != WarpGuiHolder.Screen.HISTORY) {
                    playClick(player);
                    openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort().next(),
                            holder.getSearchQuery(), 0);
                }
            }
            case 49 -> {
                playClick(player);
                player.closeInventory();
            }
            case 50 -> {
                playClick(player);
                if (click.isRightClick() && holder.getSearchQuery() != null) {
                    openBrowser(player, holder.getCategory() != null ? WarpGuiHolder.Screen.CATEGORY : WarpGuiHolder.Screen.ALL,
                            holder.getCategory(), holder.getSort(), null, 0);
                } else {
                    player.closeInventory();
                    plugin.getDialogManager().openSearchDialog(player, holder.getCategory());
                }
            }
            case 51 -> {
                if (holder.getPage() + 1 < holder.getTotalPages()) {
                    playClick(player);
                    openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort(),
                            holder.getSearchQuery(), holder.getPage() + 1);
                }
            }
        }
    }

    public void teleportRandomWarp(Player player) {
        List<PlayerWarp> eligible = new ArrayList<>();
        for (PlayerWarp w : warps.getAllWarps()) {
            if (w.isLocked() || w.hasPassword() || w.isWhitelistEnabled()) continue;
            if (w.isBanned(player.getUniqueId()) && !player.hasPermission("pw.admin.bypass")) continue;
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
        } else {
            openBrowser(player, holder.getScreen(), holder.getCategory(), holder.getSort(),
                    holder.getSearchQuery(), holder.getPage());
        }
    }

    private static void playClick(Player player) {
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.35f, 1.2f);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
