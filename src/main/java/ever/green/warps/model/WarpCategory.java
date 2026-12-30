package ever.green.warps.model;

import org.bukkit.Material;

import java.util.Locale;

public enum WarpCategory {
    SHOPS("shops", "Shop Warps", "Browse player-run chest shops and malls.", "BARREL", 2),
    COMMUNITY("community", "Community Builds", "Explore public farms, towns, and community builds.", "FARMLAND", 5),
    MINIGAMES("minigames", "Mini Game Warps", "Play player-built minigames and arenas.", "COMMAND_BLOCK", 6),
    OTHERS("others", "Other Warps", "Miscellaneous warps and cool spots around Evergreen.", "GRASS_BLOCK", 3);

    private final String id;
    private final String displayName;
    private final String description;
    private final String iconMaterialName;
    private final int hubSlot;

    WarpCategory(String id, String displayName, String description, String iconMaterialName, int hubSlot) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
        this.iconMaterialName = iconMaterialName;
        this.hubSlot = hubSlot;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }

    public Material getIcon() {
        Material m = Material.matchMaterial(iconMaterialName);
        return m != null ? m : Material.COMPASS;
    }

    public int getHubSlot() {
        return hubSlot;
    }

    public static WarpCategory fromString(String raw) {
        if (raw == null || raw.isBlank()) return OTHERS;
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("shop")) return SHOPS;
        if (lower.contains("communit") || lower.contains("town")) return COMMUNITY;
        if (lower.contains("mini") || lower.contains("game")) return MINIGAMES;
        return OTHERS;
    }
}
