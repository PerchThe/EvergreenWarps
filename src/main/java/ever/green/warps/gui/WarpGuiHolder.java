package ever.green.warps.gui;

import ever.green.warps.model.PlayerWarp;
import ever.green.warps.model.WarpCategory;
import ever.green.warps.model.WarpSort;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;

/**
 * Custom InventoryHolder storing pagination, filter, sort, and slot-to-action mappings
 * for EvergreenWarps Chest GUIs.
 */
public class WarpGuiHolder implements InventoryHolder {

    public enum Screen {
        HUB,
        ALL,
        CATEGORY,
        MY_WARPS,
        PLAYER_WARPS,
        FAVOURITES,
        HISTORY,
        SEARCH
    }

    private Inventory inventory;
    private final Screen screen;
    private final WarpCategory category;
    private final WarpSort sort;
    private final String searchQuery;
    private final int page;
    private final int totalPages;
    private java.util.UUID viewOwnerUuid;
    private String viewOwnerName;

    private final Map<Integer, PlayerWarp> warpSlots = new HashMap<>();
    private final Map<Integer, Integer> emptySponsorSlots = new HashMap<>();
    private final Map<Integer, String> shortcutCommands = new HashMap<>();

    public WarpGuiHolder(Screen screen, WarpCategory category, WarpSort sort,
                         String searchQuery, int page, int totalPages) {
        this.screen = screen;
        this.category = category;
        this.sort = sort != null ? sort : WarpSort.VISITS;
        this.searchQuery = searchQuery;
        this.page = page;
        this.totalPages = Math.max(1, totalPages);
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    public Screen getScreen() { return screen; }
    public WarpCategory getCategory() { return category; }
    public WarpSort getSort() { return sort; }
    public String getSearchQuery() { return searchQuery; }
    public int getPage() { return page; }
    public int getTotalPages() { return totalPages; }

    public java.util.UUID getViewOwnerUuid() { return viewOwnerUuid; }
    public String getViewOwnerName() { return viewOwnerName; }
    public void setViewOwner(java.util.UUID uuid, String name) {
        this.viewOwnerUuid = uuid;
        this.viewOwnerName = name;
    }

    public Map<Integer, PlayerWarp> getWarpSlots() { return warpSlots; }
    public Map<Integer, Integer> getEmptySponsorSlots() { return emptySponsorSlots; }
    public Map<Integer, String> getShortcutCommands() { return shortcutCommands; }
}
