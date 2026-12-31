package ever.green.warps.model;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PlayerWarp {

    private int id;
    private String name;
    private UUID ownerUuid;
    private String ownerName;
    private String world;
    private double x;
    private double y;
    private double z;
    private float yaw;
    private float pitch;
    private String description;
    private WarpCategory category;
    private String iconMaterial;
    private byte[] iconBytes;
    private String legacyIconBase64;
    private double cost;
    private boolean locked;
    private boolean whitelistEnabled;
    private boolean hiddenOnMap;
    private String password;
    private int visits;
    private int monthlyVisits;
    private long createdAt;

    // Sponsor state
    private int sponsorSlot; // 0 = not sponsored, 1..7 = active slot
    private long sponsorStartedAt;
    private long sponsorExpiresAt;
    private String sponsorMessage;

    // Transient cached icon ItemStack (cloned on read, invalidated on icon/owner change)
    private transient volatile ItemStack cachedBaseIcon;

    // Relational collections cached in memory for zero-lag GUI rendering
    private final Map<UUID, Integer> ratings = new ConcurrentHashMap<>();
    private final Set<UUID> banned = ConcurrentHashMap.newKeySet();
    private final Set<UUID> whitelisted = ConcurrentHashMap.newKeySet();
    private final Set<UUID> favouritedBy = ConcurrentHashMap.newKeySet();

    public PlayerWarp(int id, String name, UUID ownerUuid, String ownerName,
                      String world, double x, double y, double z, float yaw, float pitch,
                      String description, WarpCategory category, String iconMaterial,
                      byte[] iconBytes, String legacyIconBase64, double cost,
                      boolean locked, boolean whitelistEnabled, String password,
                      int visits, int monthlyVisits, long createdAt) {
        this.id = id;
        this.name = name;
        this.ownerUuid = ownerUuid;
        this.ownerName = ownerName != null ? ownerName : "Unknown";
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
        this.description = description;
        this.category = category != null ? category : WarpCategory.OTHERS;
        this.iconMaterial = iconMaterial;
        this.iconBytes = iconBytes;
        this.legacyIconBase64 = legacyIconBase64;
        this.cost = cost;
        this.locked = locked;
        this.whitelistEnabled = whitelistEnabled;
        this.password = password;
        this.visits = visits;
        this.monthlyVisits = monthlyVisits;
        this.createdAt = createdAt;
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public UUID getOwnerUuid() { return ownerUuid; }
    public void setOwnerUuid(UUID ownerUuid) {
        this.ownerUuid = ownerUuid;
        this.cachedBaseIcon = null;
    }

    public String getOwnerName() { return ownerName; }
    public void setOwnerName(String ownerName) {
        this.ownerName = ownerName != null ? ownerName : "Unknown";
        this.cachedBaseIcon = null;
    }

    public String getWorld() { return world; }
    public double getX() { return x; }
    public double getY() { return y; }
    public double getZ() { return z; }
    public float getYaw() { return yaw; }
    public float getPitch() { return pitch; }

    public void setLocation(String world, double x, double y, double z, float yaw, float pitch) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
    }

    public Location toBukkitLocation() {
        World w = Bukkit.getWorld(world);
        if (w == null) return null;
        return new Location(w, x, y, z, yaw, pitch);
    }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public WarpCategory getCategory() { return category; }
    public void setCategory(WarpCategory category) { this.category = category != null ? category : WarpCategory.OTHERS; }

    public String getIconMaterial() { return iconMaterial; }
    public void setIconMaterial(String iconMaterial) {
        this.iconMaterial = iconMaterial;
        this.cachedBaseIcon = null;
    }

    public byte[] getIconBytes() { return iconBytes; }
    public void setIconBytes(byte[] iconBytes) {
        this.iconBytes = iconBytes;
        this.cachedBaseIcon = null;
    }

    public String getLegacyIconBase64() { return legacyIconBase64; }
    public void setLegacyIconBase64(String legacyIconBase64) {
        this.legacyIconBase64 = legacyIconBase64;
        this.cachedBaseIcon = null;
    }

    public ItemStack getCachedBaseIcon() { return cachedBaseIcon; }
    public void setCachedBaseIcon(ItemStack icon) { this.cachedBaseIcon = icon; }

    public double getCost() { return cost; }
    public void setCost(double cost) { this.cost = Math.max(0.0, cost); }

    public boolean isLocked() { return locked; }
    public void setLocked(boolean locked) { this.locked = locked; }

    public boolean isWhitelistEnabled() { return whitelistEnabled; }
    public void setWhitelistEnabled(boolean whitelistEnabled) { this.whitelistEnabled = whitelistEnabled; }

    public boolean isHiddenOnMap() { return hiddenOnMap; }
    public void setHiddenOnMap(boolean hiddenOnMap) { this.hiddenOnMap = hiddenOnMap; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = (password == null || password.isBlank()) ? null : password; }
    public boolean hasPassword() { return password != null && !password.isBlank(); }

    public int getVisits() { return visits; }
    public void setVisits(int visits) { this.visits = Math.max(0, visits); }
    public int getMonthlyVisits() { return monthlyVisits; }
    public void setMonthlyVisits(int monthlyVisits) { this.monthlyVisits = Math.max(0, monthlyVisits); }
    public void incrementVisits() {
        this.visits++;
        this.monthlyVisits++;
    }

    public long getCreatedAt() { return createdAt; }

    public int getSponsorSlot() { return sponsorSlot; }
    public long getSponsorStartedAt() { return sponsorStartedAt; }
    public long getSponsorExpiresAt() { return sponsorExpiresAt; }
    public String getSponsorMessage() { return sponsorMessage; }

    public boolean isSponsorActive() {
        return sponsorSlot > 0 && sponsorExpiresAt > System.currentTimeMillis();
    }

    public void setSponsor(int slot, long startedAt, long expiresAt, String message) {
        this.sponsorSlot = slot;
        this.sponsorStartedAt = startedAt;
        this.sponsorExpiresAt = expiresAt;
        this.sponsorMessage = message;
    }

    public void clearSponsor() {
        this.sponsorSlot = 0;
        this.sponsorStartedAt = 0L;
        this.sponsorExpiresAt = 0L;
        this.sponsorMessage = null;
    }

    public boolean isOwner(UUID uuid) {
        return ownerUuid != null && ownerUuid.equals(uuid);
    }

    // Ratings
    public Map<UUID, Integer> getRatings() { return Collections.unmodifiableMap(ratings); }
    public void putRating(UUID uuid, int stars) { ratings.put(uuid, Math.max(1, Math.min(5, stars))); }
    public void removeRating(UUID uuid) { ratings.remove(uuid); }
    public int getRatingCount() { return ratings.size(); }

    public double getAverageRating() {
        if (ratings.isEmpty()) return 0.0;
        long sum = 0;
        for (int v : ratings.values()) sum += v;
        return (double) sum / ratings.size();
    }

    // Bans
    public Set<UUID> getBanned() { return Collections.unmodifiableSet(banned); }
    public boolean isBanned(UUID uuid) { return banned.contains(uuid); }
    public void addBan(UUID uuid) { banned.add(uuid); }
    public void removeBan(UUID uuid) { banned.remove(uuid); }

    // Whitelist
    public Set<UUID> getWhitelisted() { return Collections.unmodifiableSet(whitelisted); }
    public boolean isWhitelisted(UUID uuid) { return whitelisted.contains(uuid); }
    public void addWhitelist(UUID uuid) { whitelisted.add(uuid); }
    public void removeWhitelist(UUID uuid) { whitelisted.remove(uuid); }

    // Favourites
    public Set<UUID> getFavouritedBy() { return Collections.unmodifiableSet(favouritedBy); }
    public boolean isFavouritedBy(UUID uuid) { return favouritedBy.contains(uuid); }
    public void addFavourite(UUID uuid) { favouritedBy.add(uuid); }
    public void removeFavourite(UUID uuid) { favouritedBy.remove(uuid); }
    public int getFavouriteCount() { return favouritedBy.size(); }
}
