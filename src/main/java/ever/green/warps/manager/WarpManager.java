package ever.green.warps.manager;

import ever.green.warps.EvergreenWarpsPlugin;
import ever.green.warps.api.EvergreenWarpsAPI;
import ever.green.warps.api.events.EvergreenWarpCreateEvent;
import ever.green.warps.api.events.EvergreenWarpRemoveEvent;
import ever.green.warps.api.events.EvergreenWarpTeleportEvent;
import ever.green.warps.api.events.EvergreenWarpUpdateEvent;
import ever.green.warps.hooks.PluginHooks;
import ever.green.warps.model.PlayerWarp;
import ever.green.warps.model.WarpCategory;
import ever.green.warps.model.WarpSort;
import ever.green.warps.storage.WarpDatabase;
import ever.green.warps.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.VoxelShape;

import java.sql.SQLException;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.regex.Pattern;

/**
 * Core warp registry, business logic, caching, daily spotlight, monthly visit resets,
 * teleportation (with unsafe double-click confirm), and async persistence.
 */
public class WarpManager implements EvergreenWarpsAPI {

    public record ActionResult(boolean ok, String message, PlayerWarp warp) {
        public static ActionResult success(String msg, PlayerWarp warp) { return new ActionResult(true, msg, warp); }
        public static ActionResult success(String msg) { return new ActionResult(true, msg, null); }
        public static ActionResult error(String msg) { return new ActionResult(false, msg, null); }
    }

    public record SponsorSlotConfig(int slot, double price, long durationSeconds, int guiSlot) {}

    // Matches all existing Evergreen warp names (including !, ', -, ., _)
    private static final Pattern VALID_NAME = Pattern.compile("^[A-Za-z0-9_!@#$.'\\-+]{1,32}$");

    // Prevent newly created/renamed warps from colliding with command verbs (existing migrated warps still work)
    private static final Set<String> RESERVED_NAMES = Set.of(
            "open", "menu", "hub", "tp", "visit", "go", "list", "all", "top", "player", "owner", "by",
            "my", "mine", "mywarps", "fav", "favs", "favourite", "favourites", "favorite", "favorites",
            "history", "visited", "visitedwarps", "recent", "search", "find", "rtp", "random", "near", "info",
            "set", "create", "remove", "delete", "del", "manage", "edit", "settings",
            "desc", "description", "category", "cat", "icon", "reposition", "relocate", "move", "reset",
            "rename", "lock", "unlock", "password", "pw", "cost", "fee", "rate",
            "ban", "unban", "whitelist", "setowner", "transfer", "sponsor",
            "shops", "community", "minigames", "others", "other",
            "admin", "reload", "removeall", "transferall", "dbexec", "help", "?"
    );

    private final EvergreenWarpsPlugin plugin;
    private final WarpDatabase database;
    private final PluginHooks hooks;
    private final ExecutorService dbExecutor;

    private final Map<Integer, PlayerWarp> byId = new ConcurrentHashMap<>();
    private final Map<String, PlayerWarp> byNameLower = new ConcurrentHashMap<>();
    private final Map<UUID, Long> sponsorCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, WarpSort> playerSorts = new ConcurrentHashMap<>();
    private final Map<UUID, Long> playerShuffleSeeds = new ConcurrentHashMap<>();
    private final Map<UUID, Long> teleportCooldowns = new ConcurrentHashMap<>();
    private final Map<String, Long> visitCooldowns = new ConcurrentHashMap<>();
    private final Map<String, Long> unsafeConfirms = new ConcurrentHashMap<>();
    private final Map<UUID, List<Integer>> recentHistoryCache = new ConcurrentHashMap<>();
    private record CachedSkinTexture(String value, String signature) {}
    private final Map<UUID, CachedSkinTexture> skinTextureCache = new ConcurrentHashMap<>();
    private final Set<UUID> pendingTeleports = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> fallImmunityUntil = new ConcurrentHashMap<>();
    private record TicketKey(UUID worldId, int cx, int cz) {}
    private final Map<TicketKey, Integer> activeChunkTickets = new HashMap<>();
    private volatile boolean shuttingDown = false;
    private volatile boolean skullsDirty = false;
    private volatile long lastSkullsSaveAt = 0L;

    // Daily 7-warp random spotlight (1:1 with live category.yml leaderboard)
    private final Object dailySpotlightLock = new Object();
    private volatile List<Integer> dailySpotlightIds = List.of();
    private volatile long dailySpotlightUpdatedAt = 0L;

    public WarpManager(EvergreenWarpsPlugin plugin, WarpDatabase database, PluginHooks hooks) {
        this.plugin = plugin;
        this.database = database;
        this.hooks = hooks;
        this.dbExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "EvergreenWarps-DB");
            t.setDaemon(true);
            return t;
        });
    }

    public void markShuttingDown() {
        shuttingDown = true;
    }

    public boolean isShuttingDown() {
        return shuttingDown;
    }

    public void shutdown() {
        shuttingDown = true;
        if (skullsDirty) {
            saveSkinTextureCacheSync();
        }
        pendingTeleports.clear();
        fallImmunityUntil.clear();
        releaseAllChunkTickets();
        dbExecutor.shutdown();
        try {
            if (!dbExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                dbExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            dbExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public boolean hasFallImmunity(UUID uuid) {
        if (uuid == null) return false;
        Long until = fallImmunityUntil.get(uuid);
        if (until == null) return false;
        if (System.currentTimeMillis() > until) {
            fallImmunityUntil.remove(uuid);
            return false;
        }
        return true;
    }

    public void handlePlayerQuit(UUID uuid) {
        if (uuid == null) return;
        teleportCooldowns.remove(uuid);
        pendingTeleports.remove(uuid);
        fallImmunityUntil.remove(uuid);
        recentHistoryCache.remove(uuid);
        String prefix = uuid + ":";
        visitCooldowns.keySet().removeIf(k -> k.startsWith(prefix));
        unsafeConfirms.keySet().removeIf(k -> k.startsWith(prefix));
    }

    public void reloadFromDatabase() throws SQLException {
        List<PlayerWarp> all = database.loadAllWarps();
        Map<UUID, Long> loadedCooldowns = database.loadSponsorCooldowns();

        Map<Integer, PlayerWarp> nextById = new HashMap<>(all.size() * 2);
        Map<String, PlayerWarp> nextByName = new HashMap<>(all.size() * 2);
        for (PlayerWarp w : all) {
            nextById.put(w.getId(), w);
            nextByName.put(w.getName().toLowerCase(Locale.ROOT), w);
        }

        // Atomic-style swap: remove stale entries, put fresh entries (no empty-map window!)
        byId.keySet().retainAll(nextById.keySet());
        byId.putAll(nextById);
        byNameLower.keySet().retainAll(nextByName.keySet());
        byNameLower.putAll(nextByName);

        sponsorCooldowns.clear();
        sponsorCooldowns.putAll(loadedCooldowns);
        playerSorts.clear();
        for (Map.Entry<UUID, String> e : database.loadPlayerSorts().entrySet()) {
            try {
                playerSorts.put(e.getKey(), WarpSort.valueOf(e.getValue()));
            } catch (IllegalArgumentException ignored) {}
        }
        recentHistoryCache.clear();

        expireFinishedSponsors();
        loadSkinTextureCache();
        loadDailySpotlightMeta();
        refreshDailySpotlight(false);
        checkMonthlyVisitsPurge();
    }

    private void loadSkinTextureCache() {
        java.io.File ownFile = new java.io.File(plugin.getDataFolder(), "skulls.yml");
        java.io.File legacyFile = new java.io.File(plugin.getDataFolder().getParentFile(), "PlayerWarps/data/skulls.yml");
        boolean seedFromLegacy = !ownFile.isFile() && legacyFile.isFile();

        java.io.File[] candidates = new java.io.File[] { legacyFile, ownFile };
        for (java.io.File file : candidates) {
            if (!file.isFile()) continue;
            try {
                org.bukkit.configuration.file.YamlConfiguration yml = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
                ConfigurationSection skullsSec = yml.getConfigurationSection("skulls");
                if (skullsSec == null) continue;
                for (String key : skullsSec.getKeys(false)) {
                    try {
                        UUID uuid = UUID.fromString(key);
                        String val = skullsSec.getString(key + ".value");
                        String sig = skullsSec.getString(key + ".signature");
                        if (val != null && !val.isBlank()) {
                            skinTextureCache.put(uuid, new CachedSkinTexture(val, sig));
                        }
                    } catch (IllegalArgumentException ignored) {}
                }
            } catch (Throwable t) {
                plugin.getLogger().warning("Could not load skin cache from " + file.getName() + ": " + t.getMessage());
            }
        }
        if (seedFromLegacy && !skinTextureCache.isEmpty()) {
            skullsDirty = true;
            runAsync(this::saveSkinTextureCacheSync);
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            cachePlayerSkin(online);
        }
    }

    private void saveSkinTextureCacheSync() {
        if (skinTextureCache.isEmpty()) return;
        try {
            java.io.File ownFile = new java.io.File(plugin.getDataFolder(), "skulls.yml");
            if (ownFile.getParentFile() != null) ownFile.getParentFile().mkdirs();
            org.bukkit.configuration.file.YamlConfiguration yml = new org.bukkit.configuration.file.YamlConfiguration();
            for (Map.Entry<UUID, CachedSkinTexture> e : skinTextureCache.entrySet()) {
                String base = "skulls." + e.getKey();
                yml.set(base + ".value", e.getValue().value());
                if (e.getValue().signature() != null) {
                    yml.set(base + ".signature", e.getValue().signature());
                }
            }
            yml.save(ownFile);
            skullsDirty = false;
            lastSkullsSaveAt = System.currentTimeMillis();
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed saving EvergreenWarps/skulls.yml: " + t.getMessage());
        }
    }

    public void cachePlayerSkin(Player player) {
        if (player == null) return;
        try {
            com.destroystokyo.paper.profile.PlayerProfile profile = player.getPlayerProfile();
            for (com.destroystokyo.paper.profile.ProfileProperty prop : profile.getProperties()) {
                if ("textures".equals(prop.getName()) && prop.getValue() != null && !prop.getValue().isBlank()) {
                    CachedSkinTexture prev = skinTextureCache.put(
                            player.getUniqueId(),
                            new CachedSkinTexture(prop.getValue(), prop.getSignature()));
                    if (prev == null || !prop.getValue().equals(prev.value())) {
                        skullsDirty = true;
                        long now = System.currentTimeMillis();
                        if (now - lastSkullsSaveAt >= 30_000L) {
                            lastSkullsSaveAt = now;
                            runAsync(this::saveSkinTextureCacheSync);
                        }
                        for (PlayerWarp w : byId.values()) {
                            if (w.isOwner(player.getUniqueId())
                                    && w.getIconBytes() == null
                                    && w.getLegacyIconBase64() == null
                                    && w.getIconMaterial() == null) {
                                w.setCachedBaseIcon(null);
                            }
                        }
                    }
                    break;
                }
            }
        } catch (Throwable ignored) {}
    }

    // ---- EvergreenWarpsAPI implementation ----

    @Override
    public Collection<PlayerWarp> getAllWarps() {
        return Collections.unmodifiableCollection(byId.values());
    }

    @Override
    public Optional<PlayerWarp> getWarp(String name) {
        if (name == null || name.isBlank()) return Optional.empty();
        return Optional.ofNullable(byNameLower.get(name.trim().toLowerCase(Locale.ROOT)));
    }

    @Override
    public Optional<PlayerWarp> getWarpById(int id) {
        return Optional.ofNullable(byId.get(id));
    }

    @Override
    public List<PlayerWarp> getWarpsByOwner(UUID ownerUuid) {
        List<PlayerWarp> out = new ArrayList<>();
        for (PlayerWarp w : byId.values()) {
            if (w.isOwner(ownerUuid)) out.add(w);
        }
        out.sort(Comparator.comparing(PlayerWarp::getName, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    @Override
    public List<PlayerWarp> getWarpsByCategory(WarpCategory category) {
        boolean hideLocked = plugin.getConfig().getBoolean("general.hide-locked-warps", true);
        List<PlayerWarp> out = new ArrayList<>();
        for (PlayerWarp w : byId.values()) {
            if (w.getCategory() != category) continue;
            if (hideLocked && w.isLocked()) continue;
            out.add(w);
        }
        return out;
    }

    public int getPublicWarpCount() {
        boolean hideLocked = plugin.getConfig().getBoolean("general.hide-locked-warps", true);
        int count = 0;
        for (PlayerWarp w : byId.values()) {
            if (hideLocked && w.isLocked()) continue;
            count++;
        }
        return count;
    }

    @Override
    public Map<Integer, PlayerWarp> getActiveSponsors() {
        Map<Integer, PlayerWarp> active = new LinkedHashMap<>();
        long now = System.currentTimeMillis();
        for (PlayerWarp w : byId.values()) {
            if (w.getSponsorSlot() > 0 && w.getSponsorExpiresAt() > now) {
                active.put(w.getSponsorSlot(), w);
            }
        }
        return active;
    }

    @Override
    public boolean teleportPlayer(Player player, PlayerWarp warp) {
        return teleportPlayer(player, warp, null);
    }

    @Override
    public boolean teleportPlayer(Player player, String warpName) {
        Optional<PlayerWarp> opt = getWarp(warpName);
        if (opt.isEmpty()) return false;
        return teleportPlayer(player, opt.get(), null);
    }

    @Override
    public Optional<PlayerWarp> findNearestWarp(Location loc, Player viewer, UUID preferredOwner, double maxRadius) {
        if (loc == null || loc.getWorld() == null) return Optional.empty();
        String worldName = loc.getWorld().getName();
        double maxDistSq = maxRadius * maxRadius;

        PlayerWarp bestPreferred = null;
        double bestPreferredDist = Double.MAX_VALUE;
        PlayerWarp bestAny = null;
        double bestAnyDist = Double.MAX_VALUE;

        for (PlayerWarp w : byId.values()) {
            if (!w.getWorld().equalsIgnoreCase(worldName)) continue;
            if (w.isLocked() || w.hasPassword() || w.isWhitelistEnabled()) continue;
            if (viewer != null && w.isBanned(viewer.getUniqueId()) && !hasAdminBypass(viewer)) continue;

            double dx = w.getX() - loc.getX();
            double dy = w.getY() - loc.getY();
            double dz = w.getZ() - loc.getZ();
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > maxDistSq) continue;

            if (preferredOwner != null && w.isOwner(preferredOwner)) {
                if (distSq < bestPreferredDist) {
                    bestPreferredDist = distSq;
                    bestPreferred = w;
                }
            }
            if (distSq < bestAnyDist) {
                bestAnyDist = distSq;
                bestAny = w;
            }
        }
        return Optional.ofNullable(bestPreferred != null ? bestPreferred : bestAny);
    }

    public List<Map.Entry<PlayerWarp, Double>> findNearbyWarps(Location origin, Player viewer, double radius) {
        if (origin == null || origin.getWorld() == null) return List.of();
        String worldName = origin.getWorld().getName();
        double maxDistSq = radius * radius;
        List<Map.Entry<PlayerWarp, Double>> out = new ArrayList<>();
        for (PlayerWarp w : byId.values()) {
            if (!w.getWorld().equalsIgnoreCase(worldName)) continue;
            if (w.isLocked() && (viewer == null || !canManage(viewer, w))) continue;
            double dx = w.getX() - origin.getX();
            double dy = w.getY() - origin.getY();
            double dz = w.getZ() - origin.getZ();
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq <= maxDistSq) {
                out.add(new AbstractMap.SimpleImmutableEntry<>(w, Math.sqrt(distSq)));
            }
        }
        out.sort(Comparator.comparingDouble(Map.Entry::getValue));
        return out;
    }

    // ---- Daily Random Spotlight (1:1 with live category.yml leaderboard) ----

    private void loadDailySpotlightMeta() {
        try {
            String ts = database.getMeta("daily_spotlight_updated_at");
            String ids = database.getMeta("daily_spotlight_ids");
            if (ts != null && !ts.isBlank()) {
                dailySpotlightUpdatedAt = Long.parseLong(ts.trim());
            }
            if (ids != null && !ids.isBlank()) {
                List<Integer> parsed = new ArrayList<>();
                for (String part : ids.split(",")) {
                    try {
                        int id = Integer.parseInt(part.trim());
                        if (byId.containsKey(id)) parsed.add(id);
                    } catch (NumberFormatException ignored) {}
                }
                dailySpotlightIds = parsed;
            }
        } catch (Throwable ignored) {}
    }

    private boolean isSpotlightEligible(PlayerWarp w) {
        return w != null && !w.isLocked() && !w.hasPassword() && !w.isWhitelistEnabled() && !w.isSponsorActive();
    }

    private int getSpotlightSlotCount() {
        int slotsCount = plugin.getConfig().getIntegerList("daily-spotlight.gui-slots").size();
        return slotsCount > 0 ? slotsCount : 7;
    }

    public void refreshDailySpotlight(boolean force) {
        if (!plugin.getConfig().getBoolean("daily-spotlight.enabled", true)) return;
        long intervalMs = Math.max(1L, plugin.getConfig().getLong("daily-spotlight.update-hours", 24L)) * 3_600_000L;
        int slotsCount = getSpotlightSlotCount();

        synchronized (dailySpotlightLock) {
            long now = System.currentTimeMillis();
            if (!force && !dailySpotlightIds.isEmpty() && (now - dailySpotlightUpdatedAt) < intervalMs) {
                topUpDailySpotlightLocked(slotsCount);
                return;
            }

            List<PlayerWarp> eligible = new ArrayList<>();
            for (PlayerWarp w : byId.values()) {
                if (isSpotlightEligible(w)) eligible.add(w);
            }
            Collections.shuffle(eligible);
            List<Integer> picked = new ArrayList<>();
            for (int i = 0; i < Math.min(slotsCount, eligible.size()); i++) {
                picked.add(eligible.get(i).getId());
            }
            dailySpotlightIds = List.copyOf(picked);
            dailySpotlightUpdatedAt = now;

            String joined = String.join(",", picked.stream().map(String::valueOf).toList());
            runAsync(() -> {
                try {
                    database.setMeta("daily_spotlight_ids", joined);
                    database.setMeta("daily_spotlight_updated_at", String.valueOf(now));
                } catch (SQLException ignored) {}
            });
        }
    }

    private List<PlayerWarp> topUpDailySpotlightLocked(int slotsCount) {
        List<PlayerWarp> out = new ArrayList<>(slotsCount);
        List<Integer> updatedIds = new ArrayList<>(slotsCount);
        Set<Integer> seen = new java.util.HashSet<>();
        boolean changed = false;

        for (int id : dailySpotlightIds) {
            if (updatedIds.size() >= slotsCount) {
                changed = true;
                break;
            }
            PlayerWarp w = byId.get(id);
            if (isSpotlightEligible(w) && seen.add(id)) {
                out.add(w);
                updatedIds.add(id);
            } else {
                changed = true;
            }
        }

        if (out.size() < slotsCount) {
            List<PlayerWarp> candidates = new ArrayList<>();
            for (PlayerWarp w : byId.values()) {
                if (isSpotlightEligible(w) && !seen.contains(w.getId())) {
                    candidates.add(w);
                }
            }
            if (!candidates.isEmpty()) {
                Collections.shuffle(candidates);
                for (PlayerWarp w : candidates) {
                    if (out.size() >= slotsCount) break;
                    out.add(w);
                    updatedIds.add(w.getId());
                    seen.add(w.getId());
                    changed = true;
                }
            }
        }

        if (changed) {
            dailySpotlightIds = List.copyOf(updatedIds);
            String joined = String.join(",", updatedIds.stream().map(String::valueOf).toList());
            runAsync(() -> {
                try {
                    database.setMeta("daily_spotlight_ids", joined);
                } catch (SQLException ignored) {}
            });
        }
        return out;
    }

    public List<PlayerWarp> getDailySpotlightWarps() {
        int slotsCount = getSpotlightSlotCount();
        // Fast path: all slots still present and eligible
        List<Integer> current = dailySpotlightIds;
        if (current.size() == slotsCount) {
            List<PlayerWarp> out = new ArrayList<>(slotsCount);
            boolean allValid = true;
            for (int id : current) {
                PlayerWarp w = byId.get(id);
                if (isSpotlightEligible(w)) {
                    out.add(w);
                } else {
                    allValid = false;
                    break;
                }
            }
            if (allValid) return out;
        }
        synchronized (dailySpotlightLock) {
            return topUpDailySpotlightLocked(slotsCount);
        }
    }

    // ---- Monthly Visits Automatic Reset ----

    public void checkMonthlyVisitsPurge() {
        int days = plugin.getConfig().getInt("general.monthly-visits-purge-days", 30);
        if (days <= 0) return;
        try {
            String raw = database.getMeta("last_monthly_purge_at");
            long now = System.currentTimeMillis();
            if (raw == null || raw.isBlank()) {
                database.setMeta("last_monthly_purge_at", String.valueOf(now));
                return;
            }
            long last = Long.parseLong(raw.trim());
            long intervalMs = days * 86_400_000L;
            if (now - last >= intervalMs) {
                purgeMonthlyVisitsNow();
            }
        } catch (Throwable ignored) {}
    }

    public void purgeMonthlyVisitsNow() {
        long now = System.currentTimeMillis();
        for (PlayerWarp w : byId.values()) {
            w.setMonthlyVisits(0);
        }
        runAsync(() -> {
            try {
                database.resetAllMonthlyVisits();
                database.setMeta("last_monthly_purge_at", String.valueOf(now));
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to purge monthly visits", e);
            }
        });
        plugin.getLogger().info("Reset monthly warp visits for all " + byId.size() + " warps.");
    }

    // ---- Permission & Limit helpers ----

    public int getWarpLimit(Player player) {
        if (player.hasPermission("pw.admin.bypass")
                || player.hasPermission("pw.admin.*")
                || player.hasPermission("pw.limit.*")) {
            return Integer.MAX_VALUE;
        }
        int best = plugin.getConfig().getInt("general.default-warp-limit", 0);
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue()) continue;
            String perm = info.getPermission().toLowerCase(Locale.ROOT);
            if (perm.startsWith("pw.limit.")) {
                String tail = perm.substring("pw.limit.".length());
                if (tail.equals("*") || tail.equals("unlimited")) return Integer.MAX_VALUE;
                try {
                    int parsed = Integer.parseInt(tail);
                    if (parsed > best) best = parsed;
                } catch (NumberFormatException ignored) {}
            }
        }
        return best;
    }

    public boolean hasAdminBypass(Player player) {
        return player != null && (player.hasPermission("pw.admin.bypass") || player.hasPermission("pw.admin.*"));
    }

    public boolean canManage(Player player, PlayerWarp warp) {
        return warp.isOwner(player.getUniqueId())
                || player.hasPermission("pw.admin")
                || player.hasPermission("pw.admin.*")
                || player.hasPermission("pw.admin.bypass");
    }

    public boolean isSponsorAdmin(Player player) {
        return player.hasPermission("pw.admin.sponsor")
                || player.hasPermission("pw.admin.delsponsor")
                || player.hasPermission("pw.admin.*");
    }

    /**
     * Non-blocking lookup of a known player (online, Paper usercache, warp owners, or player_meta).
     * Never performs a blocking Mojang HTTP call on the main thread.
     */
    public Optional<OfflinePlayer> resolveCachedPlayer(String name) {
        if (name == null || name.isBlank()) return Optional.empty();
        String clean = name.trim();
        Player online = Bukkit.getPlayerExact(clean);
        if (online != null) return Optional.of(online);
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(clean);
        if (cached != null) return Optional.of(cached);
        for (PlayerWarp w : byId.values()) {
            if (w.getOwnerName().equalsIgnoreCase(clean)) {
                return Optional.of(Bukkit.getOfflinePlayer(w.getOwnerUuid()));
            }
        }
        try {
            UUID metaUuid = database.findUuidByPlayerName(clean);
            if (metaUuid != null) return Optional.of(Bukkit.getOfflinePlayer(metaUuid));
        } catch (SQLException ignored) {}
        return Optional.empty();
    }

    public Optional<UUID> resolveOwnerUuidByName(String ownerName) {
        return resolveCachedPlayer(ownerName).map(OfflinePlayer::getUniqueId);
    }

    public String resolveOwnerDisplayName(UUID uuid, String fallback) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        for (PlayerWarp w : byId.values()) {
            if (w.isOwner(uuid)) return w.getOwnerName();
        }
        OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
        if (op.getName() != null) return op.getName();
        try {
            String fromMeta = database.findPlayerNameByUuid(uuid);
            if (fromMeta != null && !fromMeta.isBlank()) return fromMeta;
        } catch (SQLException ignored) {}
        return fallback != null ? fallback : uuid.toString().substring(0, 8);
    }

    public int purgeWorld(CommandSender actor, String worldName) {
        if (worldName == null || worldName.isBlank()) return 0;
        List<PlayerWarp> toRemove = new ArrayList<>();
        for (PlayerWarp w : byId.values()) {
            if (w.getWorld().equalsIgnoreCase(worldName.trim())) {
                toRemove.add(w);
            }
        }
        for (PlayerWarp w : toRemove) {
            deleteWarp(actor, w);
        }
        return toRemove.size();
    }

    public String checkAccess(Player player, PlayerWarp warp) {
        if (warp.isOwner(player.getUniqueId()) || hasAdminBypass(player)) {
            return null;
        }
        if (warp.isBanned(player.getUniqueId())) {
            return "You are banned from visiting &#7db597" + warp.getName() + "&f.";
        }
        if (warp.isLocked()) {
            return "The warp &#7db597" + warp.getName() + " &fis currently locked by its owner.";
        }
        if (warp.isWhitelistEnabled() && !warp.isWhitelisted(player.getUniqueId())) {
            return "The warp &#7db597" + warp.getName() + " &fis whitelisted and you are not on its whitelist.";
        }
        return null;
    }

    // ---- Warp lifecycle ----

    public ActionResult createWarp(Player player, String rawName) {
        return createWarp(player, rawName, WarpCategory.OTHERS, null);
    }

    public ActionResult createWarp(Player player, String rawName, WarpCategory category, String description) {
        int limit = getWarpLimit(player);
        if (limit <= 0) {
            return ActionResult.error("You need &#48ab76Cassia &frank or higher to create player warps.");
        }
        if (rawName == null || rawName.isBlank()) {
            return ActionResult.error("Please provide a warp name.");
        }
        String name = rawName.trim();
        int maxLen = plugin.getConfig().getInt("general.max-name-length", 30);
        if (name.length() > maxLen || !VALID_NAME.matcher(name).matches()) {
            return ActionResult.error("Warp names must be 1–" + maxLen + " characters (letters, numbers, _, -, ', !, .).");
        }
        if (RESERVED_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
            return ActionResult.error("&#7db597" + name + " &fis a reserved command name. Please pick another warp name.");
        }
        if (byNameLower.containsKey(name.toLowerCase(Locale.ROOT))) {
            return ActionResult.error("A warp named &#7db597" + name + " &falready exists.");
        }

        Location loc = player.getLocation();
        List<String> disabledWorlds = plugin.getConfig().getStringList("general.disabled-create-worlds");
        if (!hasAdminBypass(player)) {
            for (String dw : disabledWorlds) {
                if (dw.equalsIgnoreCase(loc.getWorld().getName())) {
                    return ActionResult.error("You cannot create warps in this world.");
                }
            }
        }

        int current = getWarpsByOwner(player.getUniqueId()).size();
        if (current >= limit) {
            return ActionResult.error("You have reached your warp limit (&#7db597" + current + "/" + limit + "&f).");
        }

        String permError = hooks.checkLocationPermission(player, loc);
        if (permError != null) {
            return ActionResult.error(permError);
        }

        double createCost = plugin.getConfig().getDouble("general.create-cost", 0.0);
        if (createCost > 0 && !hasAdminBypass(player)) {
            if (!hooks.hasBalance(player, createCost)) {
                return ActionResult.error("You need &#7db597" + hooks.formatMoney(createCost) + " &fto create a warp.");
            }
        }

        String cleanDesc = null;
        if (description != null && !description.isBlank()) {
            String trimmedDesc = description.trim();
            int maxVisible = plugin.getConfig().getInt("general.max-description-length", 50);
            int visibleLen = TextUtil.stripColors(trimmedDesc).length();
            if (visibleLen > maxVisible) {
                return ActionResult.error("Description is too long (" + visibleLen + "/" + maxVisible + " visible characters).");
            }
            cleanDesc = trimmedDesc.length() > 240 ? trimmedDesc.substring(0, 240) : trimmedDesc;
        }

        PlayerWarp warp = new PlayerWarp(
                0, name, player.getUniqueId(), player.getName(),
                loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ(),
                loc.getYaw(), loc.getPitch(),
                cleanDesc, category != null ? category : WarpCategory.OTHERS, null, null, null,
                0.0, false, false, null, 0, 0, System.currentTimeMillis()
        );

        EvergreenWarpCreateEvent event = new EvergreenWarpCreateEvent(player, warp);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return ActionResult.error("Warp creation was cancelled.");
        }

        if (createCost > 0 && !hasAdminBypass(player)) {
            if (!hooks.withdraw(player, createCost)) {
                return ActionResult.error("Could not process warp creation fee.");
            }
        }

        try {
            database.insertWarp(warp);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to insert warp " + name, e);
            return ActionResult.error("Database error while creating warp.");
        }

        byId.put(warp.getId(), warp);
        byNameLower.put(warp.getName().toLowerCase(Locale.ROOT), warp);
        scheduleMapRefresh();
        return ActionResult.success("Created warp &#48ab76" + warp.getName() + "&f! Use &#7db597/" + plugin.getBaseCommand() + " manage " + warp.getName() + " &fto customize it.", warp);
    }

    public ActionResult deleteWarp(CommandSender remover, PlayerWarp warp) {
        if (remover instanceof Player p && !canManage(p, warp)) {
            return ActionResult.error("You don't own that warp.");
        }
        byId.remove(warp.getId());
        byNameLower.remove(warp.getName().toLowerCase(Locale.ROOT));
        runAsync(() -> {
            try {
                database.deleteWarp(warp.getId());
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Failed to delete warp " + warp.getName(), e);
            }
        });
        Bukkit.getPluginManager().callEvent(new EvergreenWarpRemoveEvent(remover, warp));
        scheduleMapRefresh();
        return ActionResult.success("Deleted warp &#48ab76" + warp.getName() + "&f.");
    }

    public int removeAllByOwner(CommandSender remover, OfflinePlayer target) {
        List<PlayerWarp> owned = getWarpsByOwner(target.getUniqueId());
        for (PlayerWarp w : owned) {
            deleteWarp(remover, w);
        }
        return owned.size();
    }

    public int transferAllByOwner(CommandSender actor, OfflinePlayer fromOwner, OfflinePlayer toOwner) {
        List<PlayerWarp> owned = getWarpsByOwner(fromOwner.getUniqueId());
        String newName = toOwner.getName() != null ? toOwner.getName() : toOwner.getUniqueId().toString().substring(0, 8);
        for (PlayerWarp w : owned) {
            w.setOwnerUuid(toOwner.getUniqueId());
            w.setOwnerName(newName);
            saveWarpAsync(w);
        }
        return owned.size();
    }

    public ActionResult relocateWarp(Player player, PlayerWarp warp) {
        if (!canManage(player, warp)) return ActionResult.error("You don't own that warp.");
        Location loc = player.getLocation();
        if (!hasAdminBypass(player)) {
            for (String dw : plugin.getConfig().getStringList("general.disabled-create-worlds")) {
                if (dw.equalsIgnoreCase(loc.getWorld().getName())) {
                    return ActionResult.error("You cannot relocate a warp into this world.");
                }
            }
        }
        String permError = hooks.checkLocationPermission(player, loc);
        if (permError != null) return ActionResult.error(permError);

        warp.setLocation(loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch());
        saveWarpAsync(warp);
        scheduleMapRefresh();
        return ActionResult.success("Relocated &#48ab76" + warp.getName() + " &fto your current location!", warp);
    }

    public ActionResult renameWarp(Player player, PlayerWarp warp, String newName) {
        if (!canManage(player, warp)) return ActionResult.error("You don't own that warp.");
        if (newName == null || newName.isBlank()) return ActionResult.error("Please enter a new name.");
        String clean = newName.trim();
        int maxLen = plugin.getConfig().getInt("general.max-name-length", 30);
        if (clean.length() > maxLen || !VALID_NAME.matcher(clean).matches()) {
            return ActionResult.error("Warp names must be 1–" + maxLen + " valid characters.");
        }
        String oldLower = warp.getName().toLowerCase(Locale.ROOT);
        String newLower = clean.toLowerCase(Locale.ROOT);
        if (!oldLower.equals(newLower) && RESERVED_NAMES.contains(newLower)) {
            return ActionResult.error("&#7db597" + clean + " &fis a reserved command name. Please pick another warp name.");
        }
        if (!oldLower.equals(newLower) && byNameLower.containsKey(newLower)) {
            return ActionResult.error("A warp named &#7db597" + clean + " &falready exists.");
        }
        byNameLower.remove(oldLower);
        warp.setName(clean);
        byNameLower.put(newLower, warp);
        saveWarpAsync(warp);
        scheduleMapRefresh();
        return ActionResult.success("Renamed warp to &#48ab76" + clean + "&f.", warp);
    }

    public ActionResult transferWarp(Player player, PlayerWarp warp, OfflinePlayer target) {
        if (!canManage(player, warp)) return ActionResult.error("You don't own that warp.");
        if (target == null || (!target.hasPlayedBefore() && !target.isOnline())) {
            return ActionResult.error("Player not found.");
        }
        if (warp.isSponsorActive() && plugin.getConfig().getBoolean("sponsors.prevent-transfer-while-sponsored", true)
                && !isSponsorAdmin(player)) {
            return ActionResult.error("You cannot transfer a warp while it has an active sponsor slot.");
        }
        warp.setOwnerUuid(target.getUniqueId());
        warp.setOwnerName(target.getName() != null ? target.getName() : target.getUniqueId().toString().substring(0, 8));
        saveWarpAsync(warp);
        return ActionResult.success("Transferred &#48ab76" + warp.getName() + " &fto &#7db597" + warp.getOwnerName() + "&f.", warp);
    }

    public ActionResult updateDescription(PlayerWarp warp, String desc) {
        if (desc == null || desc.isBlank()) {
            warp.setDescription(null);
            saveWarpAsync(warp);
            return ActionResult.success("Cleared description for &#48ab76" + warp.getName() + "&f.", warp);
        }
        String trimmed = desc.trim();
        int maxVisible = plugin.getConfig().getInt("general.max-description-length", 50);
        int visibleLen = TextUtil.stripColors(trimmed).length();
        if (visibleLen > maxVisible) {
            return ActionResult.error("Description is too long (" + visibleLen + "/" + maxVisible + " visible characters).");
        }
        if (trimmed.length() > 240) {
            trimmed = trimmed.substring(0, 240);
        }
        warp.setDescription(trimmed);
        saveWarpAsync(warp);
        return ActionResult.success("Updated description for &#48ab76" + warp.getName() + "&f!", warp);
    }

    public void setDescription(PlayerWarp warp, String desc) {
        if (desc == null || desc.isBlank()) {
            warp.setDescription(null);
            saveWarpAsync(warp);
            return;
        }
        String trimmed = desc.trim();
        int maxVisible = plugin.getConfig().getInt("general.max-description-length", 50);
        if (TextUtil.stripColors(trimmed).length() > maxVisible) {
            // Trim safely if called directly without validation
            if (trimmed.length() > maxVisible) trimmed = trimmed.substring(0, maxVisible);
        }
        if (trimmed.length() > 240) trimmed = trimmed.substring(0, 240);
        warp.setDescription(trimmed);
        saveWarpAsync(warp);
    }

    public void setCategory(PlayerWarp warp, WarpCategory category) {
        warp.setCategory(category);
        saveWarpAsync(warp);
    }

    public ActionResult setIconFromItem(PlayerWarp warp, ItemStack hand) {
        if (hand == null || hand.getType().isAir()) {
            return ActionResult.error("Hold an item in your main hand to set it as the warp icon.");
        }
        ItemStack copy = hand.clone();
        copy.setAmount(1);
        warp.setIconMaterial(copy.getType().name());
        warp.setIconBytes(copy.serializeAsBytes());
        warp.setLegacyIconBase64(null);
        saveWarpAsync(warp);
        return ActionResult.success("Updated icon for &#48ab76" + warp.getName() + "&f.", warp);
    }

    public ActionResult setIconFromMaterial(PlayerWarp warp, Material mat) {
        if (mat == null || mat.isAir() || !mat.isItem()) {
            return ActionResult.error("Please enter a valid obtainable Minecraft item or block name.");
        }
        ItemStack copy = new ItemStack(mat, 1);
        warp.setIconMaterial(mat.name());
        warp.setIconBytes(copy.serializeAsBytes());
        warp.setLegacyIconBase64(null);
        saveWarpAsync(warp);
        return ActionResult.success("Updated icon for &#48ab76" + warp.getName() + " &fto &#7db597"
                + mat.name().toLowerCase(Locale.ROOT).replace('_', ' ') + "&f.", warp);
    }

    public void resetIcon(PlayerWarp warp) {
        warp.setIconMaterial(null);
        warp.setIconBytes(null);
        warp.setLegacyIconBase64(null);
        saveWarpAsync(warp);
    }

    public void setCost(PlayerWarp warp, double cost) {
        warp.setCost(Math.max(0.0, cost));
        saveWarpAsync(warp);
    }

    public void setPassword(PlayerWarp warp, String password) {
        int maxLen = plugin.getConfig().getInt("general.max-password-length", 15);
        if (password != null && password.length() > maxLen) {
            password = password.substring(0, maxLen);
        }
        warp.setPassword(password);
        saveWarpAsync(warp);
    }

    public void setLocked(PlayerWarp warp, boolean locked) {
        warp.setLocked(locked);
        saveWarpAsync(warp);
        fireWarpUpdate(warp);
        scheduleMapRefresh();
    }

    public void setHiddenOnMap(PlayerWarp warp, boolean hidden) {
        warp.setHiddenOnMap(hidden);
        saveWarpAsync(warp);
        fireWarpUpdate(warp);
        scheduleMapRefresh();
    }

    private void fireWarpUpdate(PlayerWarp warp) {
        if (!plugin.isEnabled() || warp == null) return;
        Runnable call = () -> Bukkit.getPluginManager().callEvent(new EvergreenWarpUpdateEvent(warp));
        if (Bukkit.isPrimaryThread()) call.run();
        else Bukkit.getScheduler().runTask(plugin, call);
    }

    public void setWhitelistEnabled(PlayerWarp warp, boolean enabled) {
        warp.setWhitelistEnabled(enabled);
        saveWarpAsync(warp);
        scheduleMapRefresh();
    }

    // ---- Bans, Whitelist, Ratings, Favourites ----

    public ActionResult banPlayer(PlayerWarp warp, OfflinePlayer target, String reason) {
        if (target == null || target.getUniqueId().equals(warp.getOwnerUuid())) {
            return ActionResult.error("You cannot ban the warp owner.");
        }
        UUID uuid = target.getUniqueId();
        warp.addBan(uuid);
        boolean removeRating = plugin.getConfig().getBoolean("general.remove-rating-on-ban", true);
        if (removeRating) {
            warp.removeRating(uuid);
        }
        runAsync(() -> {
            try {
                database.addBan(warp.getId(), uuid, reason);
                if (removeRating) database.deleteRating(warp.getId(), uuid);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to save ban for warp " + warp.getName(), e);
            }
        });
        String targetName = target.getName() != null ? target.getName() : uuid.toString().substring(0, 8);
        return ActionResult.success("Banned &#7db597" + targetName + " &ffrom &#48ab76" + warp.getName() + "&f.", warp);
    }

    public ActionResult unbanPlayer(PlayerWarp warp, OfflinePlayer target) {
        if (target == null) return ActionResult.error("Player not found.");
        UUID uuid = target.getUniqueId();
        if (!warp.isBanned(uuid)) return ActionResult.error("That player is not banned from this warp.");
        warp.removeBan(uuid);
        runAsync(() -> {
            try {
                database.removeBan(warp.getId(), uuid);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to remove ban", e);
            }
        });
        String targetName = target.getName() != null ? target.getName() : uuid.toString().substring(0, 8);
        return ActionResult.success("Unbanned &#7db597" + targetName + " &ffrom &#48ab76" + warp.getName() + "&f.", warp);
    }

    public ActionResult addWhitelist(PlayerWarp warp, OfflinePlayer target) {
        if (target == null) return ActionResult.error("Player not found.");
        UUID uuid = target.getUniqueId();
        warp.addWhitelist(uuid);
        runAsync(() -> {
            try {
                database.addWhitelist(warp.getId(), uuid);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to save whitelist", e);
            }
        });
        String targetName = target.getName() != null ? target.getName() : uuid.toString().substring(0, 8);
        return ActionResult.success("Added &#7db597" + targetName + " &fto &#48ab76" + warp.getName() + "&f's whitelist.", warp);
    }

    public ActionResult removeWhitelist(PlayerWarp warp, OfflinePlayer target) {
        if (target == null) return ActionResult.error("Player not found.");
        UUID uuid = target.getUniqueId();
        warp.removeWhitelist(uuid);
        runAsync(() -> {
            try {
                database.removeWhitelist(warp.getId(), uuid);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to remove whitelist", e);
            }
        });
        String targetName = target.getName() != null ? target.getName() : uuid.toString().substring(0, 8);
        return ActionResult.success("Removed &#7db597" + targetName + " &ffrom &#48ab76" + warp.getName() + "&f's whitelist.", warp);
    }

    public boolean toggleFavourite(Player player, PlayerWarp warp) {
        UUID uuid = player.getUniqueId();
        boolean added;
        if (warp.isFavouritedBy(uuid)) {
            warp.removeFavourite(uuid);
            added = false;
            runAsync(() -> {
                try { database.removeFavourite(warp.getId(), uuid); } catch (SQLException ignored) {}
            });
        } else {
            warp.addFavourite(uuid);
            added = true;
            runAsync(() -> {
                try { database.addFavourite(warp.getId(), uuid); } catch (SQLException ignored) {}
            });
        }
        return added;
    }

    public ActionResult rateWarp(Player player, PlayerWarp warp, int stars) {
        if (!player.hasPermission("pw.rate") && !player.hasPermission("pw.admin")) {
            return ActionResult.error("You don't have permission to rate warps.");
        }
        if (warp.isOwner(player.getUniqueId())) {
            return ActionResult.error("You cannot rate your own warp.");
        }
        if (plugin.getConfig().getBoolean("general.block-altaccount-rating", true)
                && player.hasPermission("altaccount")
                && !hasAdminBypass(player)) {
            return ActionResult.error("Alt accounts are not allowed to rate warps.");
        }
        if (plugin.getConfig().getBoolean("general.block-banned-from-rating", true)
                && warp.isBanned(player.getUniqueId())
                && !hasAdminBypass(player)) {
            return ActionResult.error("You cannot rate a warp you are banned from.");
        }
        int clamped = Math.max(1, Math.min(5, stars));
        warp.putRating(player.getUniqueId(), clamped);
        runAsync(() -> {
            try { database.setRating(warp.getId(), player.getUniqueId(), clamped); } catch (SQLException ignored) {}
        });
        return ActionResult.success("Rated &#48ab76" + warp.getName() + " &fwith &#7db597" + clamped + " ★&f!", warp);
    }

    public ActionResult removeRating(Player player, PlayerWarp warp) {
        warp.removeRating(player.getUniqueId());
        runAsync(() -> {
            try { database.deleteRating(warp.getId(), player.getUniqueId()); } catch (SQLException ignored) {}
        });
        return ActionResult.success("Removed your rating from &#48ab76" + warp.getName() + "&f.", warp);
    }

    // ---- Sponsors ----

    public Map<Integer, SponsorSlotConfig> getSponsorSlotConfigs() {
        Map<Integer, SponsorSlotConfig> out = new LinkedHashMap<>();
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("sponsors.slots");
        if (sec == null) return out;
        for (String key : sec.getKeys(false)) {
            try {
                int slot = Integer.parseInt(key);
                double price = sec.getDouble(key + ".price", 250.0);
                long dur = sec.getLong(key + ".duration-seconds", 604800L);
                int guiSlot = sec.getInt(key + ".gui-slot", 18 + slot);
                out.put(slot, new SponsorSlotConfig(slot, price, dur, guiSlot));
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    public long getSponsorCooldownRemainingSeconds(UUID playerUuid) {
        long until = sponsorCooldowns.getOrDefault(playerUuid, 0L);
        long now = System.currentTimeMillis();
        return until > now ? (until - now) / 1000L : 0L;
    }

    public ActionResult purchaseSponsor(Player player, PlayerWarp warp, int slot, String sponsorMessage) {
        if (!plugin.getConfig().getBoolean("sponsors.enabled", true)) {
            return ActionResult.error("Warp sponsoring is currently disabled.");
        }
        if (!canManage(player, warp)) {
            return ActionResult.error("You can only sponsor your own warps.");
        }
        SponsorSlotConfig cfg = getSponsorSlotConfigs().get(slot);
        if (cfg == null) {
            return ActionResult.error("Sponsor slot #" + slot + " does not exist.");
        }

        expireFinishedSponsors();
        Map<Integer, PlayerWarp> active = getActiveSponsors();
        if (active.containsKey(slot)) {
            return ActionResult.error("Sponsor slot #" + slot + " is already occupied by &#7db597" + active.get(slot).getName() + "&f.");
        }

        if (!isSponsorAdmin(player)) {
            int maxPerPlayer = plugin.getConfig().getInt("sponsors.per-player-limit", 1);
            long ownedActive = active.values().stream().filter(w -> w.isOwner(player.getUniqueId())).count();
            if (ownedActive >= maxPerPlayer) {
                return ActionResult.error("You already have an active sponsored warp.");
            }
            long remSec = getSponsorCooldownRemainingSeconds(player.getUniqueId());
            if (remSec > 0) {
                return ActionResult.error("You can sponsor another warp in &#7db597" + TextUtil.formatDuration(remSec) + "&f.");
            }
            if (!hooks.hasBalance(player, cfg.price())) {
                return ActionResult.error("You need &#7db597" + hooks.formatMoney(cfg.price()) + " &fto purchase this sponsor slot.");
            }
            if (!hooks.withdraw(player, cfg.price())) {
                return ActionResult.error("Could not withdraw sponsor payment.");
            }
        }

        long now = System.currentTimeMillis();
        long expires = now + (cfg.durationSeconds() * 1000L);
        int maxMsg = plugin.getConfig().getInt("general.max-sponsor-message-length", 64);
        String cleanMsg = (sponsorMessage == null || sponsorMessage.isBlank()) ? null : sponsorMessage.trim();
        if (cleanMsg != null && cleanMsg.length() > maxMsg) cleanMsg = cleanMsg.substring(0, maxMsg);

        warp.setSponsor(slot, now, expires, cleanMsg);
        saveWarpAsync(warp);
        fireWarpUpdate(warp);

        long cdSec = plugin.getConfig().getLong("sponsors.player-cooldown-seconds", 601200L);
        if (cdSec > 0 && !isSponsorAdmin(player)) {
            // Cooldown starts when the sponsor expires (matches legacy PlayerWarps behavior)
            long cdUntil = expires + (cdSec * 1000L);
            sponsorCooldowns.put(player.getUniqueId(), cdUntil);
            runAsync(() -> {
                try { database.savePlayerMeta(player.getUniqueId(), player.getName(), cdUntil); } catch (SQLException ignored) {}
            });
        }

        return ActionResult.success("Sponsored &#48ab76" + warp.getName() + " &fin slot &#7db597#" + slot + " &ffor &#7db597" + TextUtil.formatDuration(cfg.durationSeconds()) + "&f!", warp);
    }

    public WarpSort getPlayerSort(UUID uuid) {
        if (uuid == null) return WarpSort.MONTHLY_VISITS;
        return playerSorts.getOrDefault(uuid, WarpSort.MONTHLY_VISITS);
    }

    public void setPlayerSort(Player player, WarpSort sort) {
        if (player == null || sort == null) return;
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        playerSorts.put(uuid, sort);
        if (sort == WarpSort.RANDOM) {
            reshufflePlayerSeed(uuid);
        }
        runAsync(() -> {
            try {
                database.savePlayerSort(uuid, name, sort.name());
            } catch (SQLException ignored) {}
        });
    }

    public long getPlayerShuffleSeed(UUID uuid) {
        if (uuid == null) return ThreadLocalRandom.current().nextLong();
        return playerShuffleSeeds.computeIfAbsent(uuid, k -> ThreadLocalRandom.current().nextLong());
    }

    public long reshufflePlayerSeed(UUID uuid) {
        long next = ThreadLocalRandom.current().nextLong();
        if (uuid != null) {
            playerShuffleSeeds.put(uuid, next);
        }
        return next;
    }

    public ActionResult removeSponsorNoRefund(CommandSender actor, PlayerWarp warp) {
        if (!warp.isSponsorActive()) {
            return ActionResult.error("That warp does not have an active sponsor slot.");
        }
        if (actor instanceof Player p) {
            boolean allowed = warp.isOwner(p.getUniqueId()) || isSponsorAdmin(p) || hasAdminBypass(p);
            if (!allowed) {
                return ActionResult.error("You don't have permission to remove this warp's sponsor.");
            }
        }
        int slot = warp.getSponsorSlot();
        warp.clearSponsor();
        saveWarpAsync(warp);
        fireWarpUpdate(warp);

        // If the owner ended their own sponsor early, start cooldown from now (not original expiry)
        long cdSec = plugin.getConfig().getLong("sponsors.player-cooldown-seconds", 601200L);
        if (cdSec > 0 && actor instanceof Player p && warp.isOwner(p.getUniqueId()) && !isSponsorAdmin(p)) {
            long cdUntil = System.currentTimeMillis() + (cdSec * 1000L);
            sponsorCooldowns.put(p.getUniqueId(), cdUntil);
            runAsync(() -> {
                try { database.savePlayerMeta(p.getUniqueId(), p.getName(), cdUntil); } catch (SQLException ignored) {}
            });
        }
        return ActionResult.success("Removed sponsor slot &#7db597#" + slot + " &ffrom &#48ab76" + warp.getName() + " &7(no refund)&f.", warp);
    }

    public ActionResult cancelSponsorWithRefund(CommandSender actor, PlayerWarp warp) {
        if (!warp.isSponsorActive()) {
            return ActionResult.error("That warp does not have an active sponsor slot.");
        }
        int slot = warp.getSponsorSlot();
        UUID ownerUuid = warp.getOwnerUuid();
        String ownerName = warp.getOwnerName();
        warp.clearSponsor();
        saveWarpAsync(warp);
        fireWarpUpdate(warp);

        // Admin cancel with refund clears the player's sponsor cooldown
        sponsorCooldowns.remove(ownerUuid);
        runAsync(() -> {
            try { database.savePlayerMeta(ownerUuid, ownerName, 0L); } catch (SQLException ignored) {}
        });

        boolean refund = plugin.getConfig().getBoolean("sponsors.cancel-refund", true);
        if (refund) {
            SponsorSlotConfig cfg = getSponsorSlotConfigs().get(slot);
            if (cfg != null && cfg.price() > 0) {
                OfflinePlayer owner = Bukkit.getOfflinePlayer(warp.getOwnerUuid());
                hooks.deposit(owner, cfg.price());
                return ActionResult.success("Removed sponsor from &#48ab76" + warp.getName()
                        + " &fand refunded &#7db597" + hooks.formatMoney(cfg.price()) + " &fto &f" + warp.getOwnerName() + "&f.", warp);
            }
        }
        return ActionResult.success("Removed sponsor from &#48ab76" + warp.getName() + "&f.", warp);
    }

    public void removeSponsor(PlayerWarp warp) {
        warp.clearSponsor();
        saveWarpAsync(warp);
    }

    public void expireFinishedSponsors() {
        long now = System.currentTimeMillis();
        long cdSec = plugin.getConfig().getLong("sponsors.player-cooldown-seconds", 601200L);
        for (PlayerWarp w : byId.values()) {
            if (w.getSponsorSlot() > 0 && w.getSponsorExpiresAt() <= now) {
                long expiredAt = w.getSponsorExpiresAt();
                UUID ownerUuid = w.getOwnerUuid();
                String ownerName = w.getOwnerName();
                String warpName = w.getName();

                w.clearSponsor();
                saveWarpAsync(w);
                fireWarpUpdate(w);

                // Ensure post-expiry cooldown is applied (also upgrades any active sponsors bought before this fix)
                if (cdSec > 0) {
                    long expectedCdUntil = expiredAt + (cdSec * 1000L);
                    long existingCd = sponsorCooldowns.getOrDefault(ownerUuid, 0L);
                    if (expectedCdUntil > existingCd) {
                        sponsorCooldowns.put(ownerUuid, expectedCdUntil);
                        runAsync(() -> {
                            try { database.savePlayerMeta(ownerUuid, ownerName, expectedCdUntil); } catch (SQLException ignored) {}
                        });
                    }
                }

                Player onlineOwner = Bukkit.getPlayer(ownerUuid);
                if (onlineOwner != null && onlineOwner.isOnline()) {
                    sendSponsorEndedMessage(onlineOwner, warpName);
                } else {
                    runAsync(() -> {
                        try { database.savePendingExpiredSponsor(ownerUuid, ownerName, warpName); } catch (SQLException ignored) {}
                    });
                }
            }
        }
    }

    public void sendSponsorLoginNudge(Player player) {
        if (player == null || !player.isOnline()) return;
        UUID uuid = player.getUniqueId();

        // 1. Warn if any active sponsored warp has < 24 hours left
        long now = System.currentTimeMillis();
        long dayMs = 86_400_000L;
        for (PlayerWarp w : byId.values()) {
            if (w.isOwner(uuid) && w.isSponsorActive()) {
                long remMs = w.getSponsorExpiresAt() - now;
                if (remMs > 0 && remMs <= dayMs) {
                    String remStr = TextUtil.formatDuration(remMs / 1000L);
                    Component msg = TextUtil.color("&8» &fYour sponsored warp &#48ab76" + w.getName()
                                    + " &7(Slot #" + w.getSponsorSlot() + ") &fexpires in &#7db597" + remStr + "&f!")
                            .hoverEvent(HoverEvent.showText(TextUtil.color("&#48ab76Sponsored Warp\n\n&#7db597Click here &fto manage &#48ab76" + w.getName() + "&f.")))
                            .clickEvent(ClickEvent.runCommand("/" + plugin.getBaseCommand() + " manage " + w.getName()));
                    player.sendMessage(msg);
                }
            }
        }

        // 2. One-time notice if their sponsor expired while they were offline
        runAsync(() -> {
            try {
                String expiredWarpName = database.consumePendingExpiredSponsor(uuid);
                if (expiredWarpName != null && !expiredWarpName.isBlank() && plugin.isEnabled()) {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        Player online = Bukkit.getPlayer(uuid);
                        if (online != null && online.isOnline()) {
                            sendSponsorEndedMessage(online, expiredWarpName);
                        }
                    });
                }
            } catch (SQLException ignored) {}
        });
    }

    private void sendSponsorEndedMessage(Player player, String warpName) {
        String base = "/" + plugin.getBaseCommand();
        long remCd = isSponsorAdmin(player) ? 0L : getSponsorCooldownRemainingSeconds(player.getUniqueId());
        String suffix = remCd > 0
                ? " You can sponsor again in &#7db597" + TextUtil.formatDuration(remCd) + "&f."
                : " Use &#7db597" + base + " &fto sponsor again.";
        Component msg = TextUtil.color("&8» &fYour 7-day sponsor for &#48ab76" + warpName
                        + " &fhas ended!" + suffix)
                .hoverEvent(HoverEvent.showText(TextUtil.color("&#48ab76Player Warps\n\n&#7db597Click here &fto open " + base + ".")))
                .clickEvent(ClickEvent.runCommand(base));
        player.sendMessage(msg);
    }

    // ---- Teleportation (with 1:1 Unsafe Double-Click Confirmation) ----

    public boolean isLocationSafe(PlayerWarp warp) {
        Location loc = warp.toBukkitLocation();
        if (loc == null) return false;
        return ensureSafeLocation(loc) != null;
    }

    public boolean teleportPlayer(Player player, PlayerWarp warp, String providedPassword) {
        if (!player.hasPermission("pw.warp")
                && !player.hasPermission("pw.teleport")
                && !player.hasPermission("pw.use")
                && !player.hasPermission("pw.admin")
                && !player.hasPermission("pw.admin.*")) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "You don't have permission to teleport to warps."));
            return false;
        }

        String accessError = checkAccess(player, warp);
        if (accessError != null) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + accessError));
            return false;
        }

        boolean bypass = warp.isOwner(player.getUniqueId())
                || player.hasPermission("pw.admin.bypass")
                || player.hasPermission("pw.admin.*");
        boolean bypassPassword = bypass || player.hasPermission("pw.admin.password");
        if (warp.hasPassword() && !bypassPassword) {
            if (providedPassword == null) {
                plugin.getDialogManager().openPasswordPrompt(player, warp);
                return false;
            }
            if (!warp.getPassword().equals(providedPassword)) {
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Incorrect password for &#7db597" + warp.getName() + "&f."));
                return false;
            }
        }

        Location rawTarget = warp.toBukkitLocation();
        if (rawTarget == null) {
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "The world &#7db597" + warp.getWorld() + " &fis not currently loaded."));
            return false;
        }

        long tpCdSec = plugin.getConfig().getLong("general.teleport-cooldown-seconds", 1L);
        if (tpCdSec > 0 && !bypass) {
            long now = System.currentTimeMillis();
            long last = teleportCooldowns.getOrDefault(player.getUniqueId(), 0L);
            if (now - last < tpCdSec * 1000L) {
                return false;
            }
        }

        if (!pendingTeleports.add(player.getUniqueId())) {
            return false;
        }

        // Preload the surrounding chunk neighborhood asynchronously (default 7x7 = radius 3)
        // with urgent I/O priority + temporary chunk tickets so the entire warp area is loaded
        // cleanly before teleporting (zero half-loaded void walls, 0ms wait if already loaded!).
        org.bukkit.World world = rawTarget.getWorld();
        int centerCx = rawTarget.getBlockX() >> 4;
        int centerCz = rawTarget.getBlockZ() >> 4;
        int radius = Math.clamp(plugin.getConfig().getInt("general.preload-chunk-radius", 3), 1, 5);

        List<int[]> coords = new ArrayList<>((radius * 2 + 1) * (radius * 2 + 1));
        boolean allAlreadyLoaded = true;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int cx = centerCx + dx;
                int cz = centerCz + dz;
                coords.add(new int[]{cx, cz, (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) ? 1 : 0});
                if (!world.isChunkLoaded(cx, cz)) {
                    allAlreadyLoaded = false;
                }
            }
        }

        if (allAlreadyLoaded) {
            completeTeleport(player, warp, rawTarget, bypass, tpCdSec, false);
            return true;
        }

        player.sendActionBar(TextUtil.color("&#48ab76✦ &fLoading &#7db597" + warp.getName() + "&f..."));

        List<TicketKey> heldTickets = new ArrayList<>(coords.size());
        List<java.util.concurrent.CompletableFuture<org.bukkit.Chunk>> chunkFutures = new ArrayList<>(coords.size());
        for (int[] c : coords) {
            int cx = c[0];
            int cz = c[1];
            boolean generate = c[2] == 1;
            TicketKey key = acquireChunkTicket(world, cx, cz);
            if (key != null) {
                heldTickets.add(key);
            }
            if (!world.isChunkLoaded(cx, cz)) {
                chunkFutures.add(world.getChunkAtAsync(cx, cz, generate, true)
                        .exceptionally(ex -> null));
            }
        }

        java.util.concurrent.CompletableFuture<Void> allLoaded = java.util.concurrent.CompletableFuture
                .allOf(chunkFutures.toArray(new java.util.concurrent.CompletableFuture[0]))
                .orTimeout(3L, TimeUnit.SECONDS);

        allLoaded.whenComplete((ignored, err) -> {
            if (shuttingDown || !plugin.isEnabled()) {
                pendingTeleports.remove(player.getUniqueId());
                return;
            }
            // Wait 1 tick after async chunk load finishes so blocks/entities settle cleanly
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!heldTickets.isEmpty()) {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> releaseChunkTickets(heldTickets), 60L);
                }
                completeTeleport(player, warp, rawTarget, bypass, tpCdSec, true);
            }, 1L);
        });
        return true;
    }

    private TicketKey acquireChunkTicket(org.bukkit.World world, int cx, int cz) {
        TicketKey key = new TicketKey(world.getUID(), cx, cz);
        synchronized (activeChunkTickets) {
            int prev = activeChunkTickets.getOrDefault(key, 0);
            activeChunkTickets.put(key, prev + 1);
            if (prev == 0) {
                world.addPluginChunkTicket(cx, cz, plugin);
            }
        }
        return key;
    }

    private void releaseChunkTickets(List<TicketKey> keys) {
        if (keys == null || keys.isEmpty()) return;
        synchronized (activeChunkTickets) {
            for (TicketKey key : keys) {
                Integer cur = activeChunkTickets.get(key);
                if (cur == null) continue;
                if (cur <= 1) {
                    activeChunkTickets.remove(key);
                    org.bukkit.World w = Bukkit.getWorld(key.worldId());
                    if (w != null) {
                        w.removePluginChunkTicket(key.cx(), key.cz(), plugin);
                    }
                } else {
                    activeChunkTickets.put(key, cur - 1);
                }
            }
        }
    }

    private void releaseAllChunkTickets() {
        synchronized (activeChunkTickets) {
            activeChunkTickets.clear();
        }
        for (org.bukkit.World w : Bukkit.getWorlds()) {
            try {
                w.removePluginChunkTickets(plugin);
            } catch (Throwable ignored) {}
        }
    }

    private void completeTeleport(Player player, PlayerWarp warp, Location rawTarget, boolean bypass, long tpCdSec, boolean clearActionBar) {
        UUID uuid = player.getUniqueId();
        if (!player.isOnline()) {
            pendingTeleports.remove(uuid);
            return;
        }
        if (!byId.containsKey(warp.getId())) {
            pendingTeleports.remove(uuid);
            player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Warp &#7db597" + warp.getName() + " &fno longer exists."));
            return;
        }

        // Always snap cleanly onto the exact floor VoxelShape surface (even for admins/owners!)
        // so carpets, bottom slabs, snow, stairs, soul sand, and block edges never clip you into the ground.
        Location target = snapToCleanLanding(rawTarget);
        if (plugin.getConfig().getBoolean("general.safe-teleport-check", true) && !bypass) {
            Location safe = ensureSafeLocation(target);
            if (safe == null) {
                pendingTeleports.remove(uuid);
                long confirmSec = plugin.getConfig().getLong("general.unsafe-confirm-seconds", 5L);
                String confirmKey = uuid + ":" + warp.getId();
                long now = System.currentTimeMillis();
                Long prev = unsafeConfirms.get(confirmKey);
                if (prev == null || (now - prev) > confirmSec * 1000L) {
                    unsafeConfirms.put(confirmKey, now);
                    player.sendMessage(TextUtil.color(TextUtil.PREFIX + "&c" + warp.getName()
                            + " appears unsafe! &fClick or run &#7db597/" + plugin.getBaseCommand() + " " + warp.getName()
                            + " &fagain within " + confirmSec + "s to teleport anyway."));
                    return;
                }
                unsafeConfirms.remove(confirmKey);
            } else {
                target = safe;
            }
        }

        double cost = plugin.getConfig().getBoolean("general.allow-warp-cost", false) ? warp.getCost() : 0.0;
        if (cost > 0 && !bypass) {
            if (!hooks.hasBalance(player, cost)) {
                pendingTeleports.remove(uuid);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + "You need &#7db597" + hooks.formatMoney(cost) + " &fto visit &#48ab76" + warp.getName() + "&f."));
                return;
            }
        }

        EvergreenWarpTeleportEvent event = new EvergreenWarpTeleportEvent(player, warp);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            pendingTeleports.remove(uuid);
            return;
        }

        if (cost > 0 && !bypass) {
            if (!hooks.withdraw(player, cost)) {
                pendingTeleports.remove(uuid);
                player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Could not process warp entry fee."));
                return;
            }
            hooks.deposit(Bukkit.getOfflinePlayer(warp.getOwnerUuid()), cost);
        }

        // Stamp cooldown ONLY once all checks, confirmation, cost, and event succeed
        if (tpCdSec > 0 && !bypass) {
            teleportCooldowns.put(uuid, System.currentTimeMillis());
        }

        hooks.saveBackLocation(player);

        // Dismount vehicles & zero momentum before teleporting so downward velocity never drives into the floor
        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }
        player.setFallDistance(0f);
        player.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
        fallImmunityUntil.put(uuid, System.currentTimeMillis() + 1500L);

        Location finalTarget = target;
        player.teleportAsync(finalTarget).whenComplete((ok, err) -> {
            pendingTeleports.remove(uuid);
            if (err != null || !Boolean.TRUE.equals(ok) || shuttingDown || !plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                player.setFallDistance(0f);
                player.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
                if (clearActionBar) {
                    player.sendActionBar(net.kyori.adventure.text.Component.empty());
                }

                player.sendMessage(TextUtil.color(TextUtil.PREFIX + "Successfully teleported to &#48ab76" + warp.getName() + "&f!"));

                if (hooks.shouldShowTeleportParticles(player)) {
                    Location footLoc = finalTarget.clone().add(0, 0.35, 0);
                    player.spawnParticle(Particle.END_ROD, footLoc, 10, 0.35, 0.2, 0.35, 0.02);
                }
                if (hooks.shouldPlayTeleportSound(player)) {
                    player.playSound(finalTarget, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.45f, 1.35f);
                }

                if (!warp.isOwner(uuid)) {
                    long visitCd = plugin.getConfig().getLong("general.visit-cooldown-seconds", 60L) * 1000L;
                    String visitKey = uuid + ":" + warp.getId();
                    long now = System.currentTimeMillis();
                    if (now - visitCooldowns.getOrDefault(visitKey, 0L) >= visitCd) {
                        visitCooldowns.put(visitKey, now);
                        warp.incrementVisits();
                        saveWarpAsync(warp);
                    }

                    Player owner = Bukkit.getPlayer(warp.getOwnerUuid());
                    if (owner != null && owner.isOnline() && hooks.shouldNotifyWarpVisit(owner)) {
                        owner.sendMessage(TextUtil.color(TextUtil.PREFIX + "&#7db597" + player.getName()
                                + " &fvisited your warp &#48ab76" + warp.getName() + "&f."));
                    }
                }

                recordHistory(uuid, warp.getId());
            });
        });
    }

    /**
     * Snaps a teleport landing cleanly onto the exact VoxelShape top surface (+0.02 micro-cushion)
     * and nudges horizontally to block center if the saved X/Z sits on a block seam clipping a wall.
     */
    private Location snapToCleanLanding(Location raw) {
        Location loc = raw.clone();
        if (loc.getWorld() == null) return loc;

        Block feet = loc.getBlock();
        double feetMaxY = getMaxCollisionY(feet);
        if (feetMaxY > 0.0 && feetMaxY <= 1.0) {
            double surfaceY = feet.getY() + feetMaxY;
            if (loc.getY() < surfaceY + 0.02) {
                Location candidate = loc.clone();
                candidate.setY(surfaceY + 0.02);
                if (!wouldSuffocate(candidate)) {
                    loc = candidate;
                }
            }
        } else {
            Block below = feet.getRelative(0, -1, 0);
            double belowMaxY = getMaxCollisionY(below);
            if (belowMaxY > 0.0) {
                double surfaceY = below.getY() + belowMaxY;
                if (loc.getY() >= surfaceY - 0.15 && loc.getY() < surfaceY + 0.02) {
                    loc.setY(surfaceY + 0.02);
                }
            }
        }

        // If saved X/Z sits within 0.25 of a block border and clips an adjacent solid wall/chest, nudge to block center
        if (wouldSuffocate(loc)) {
            Location centered = loc.clone();
            centered.setX(loc.getBlockX() + 0.5);
            centered.setZ(loc.getBlockZ() + 0.5);
            if (!wouldSuffocate(centered)) {
                loc = centered;
            }
        }
        return loc;
    }

    private static double getMaxCollisionY(Block block) {
        if (block == null || block.getType().isAir()) return 0.0;
        VoxelShape shape = block.getCollisionShape();
        double max = 0.0;
        for (BoundingBox box : shape.getBoundingBoxes()) {
            if (box.getMaxY() > max) max = box.getMaxY();
        }
        return max;
    }

    private Location ensureSafeLocation(Location loc) {
        if (loc.getY() < loc.getWorld().getMinHeight() + 1) return null;
        Block feet = loc.getBlock();
        Block head = feet.getRelative(0, 1, 0);
        Block below = feet.getRelative(0, -1, 0);

        if (isHazard(feet.getType()) || isHazard(head.getType()) || isHazard(below.getType())) {
            return null;
        }

        // Check ground support: either feet itself has a floor collision below player's Y (e.g. bottom slab/stair/path),
        // or the block directly below (or 1 block further down) is solid/collidable & non-hazardous.
        boolean supported = hasFloorSupport(feet, loc.getY()) || hasAnyCollision(below);
        if (!supported) {
            Block below2 = below.getRelative(0, -1, 0);
            if (!hasAnyCollision(below2) || isHazard(below2.getType())) {
                return null;
            }
        }

        // Exact collision overlap check so standing on slabs, stairs, trapdoors, carpets, paths, or soul sand works cleanly
        if (wouldSuffocate(loc)) {
            Location raised = loc.clone().add(0, 1.0, 0);
            Block upFeet = raised.getBlock();
            Block upHead = upFeet.getRelative(0, 1, 0);
            if (!isHazard(upFeet.getType()) && !isHazard(upHead.getType()) && !wouldSuffocate(raised)) {
                return raised;
            }
            return null;
        }
        return loc;
    }

    private static boolean hasFloorSupport(Block feetBlock, double playerY) {
        VoxelShape shape = feetBlock.getCollisionShape();
        if (shape.getBoundingBoxes().isEmpty()) return false;
        double localY = playerY - feetBlock.getY();
        for (BoundingBox box : shape.getBoundingBoxes()) {
            if (box.getMaxY() <= localY + 0.06 && box.getMaxY() > 0.0) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyCollision(Block block) {
        if (block.getType().isAir()) return false;
        return !block.getCollisionShape().getBoundingBoxes().isEmpty();
    }

    private static boolean wouldSuffocate(Location loc) {
        // Player hitbox is 0.6 wide x 1.8 tall; shrink slightly to avoid edge-touch false positives
        BoundingBox playerBox = new BoundingBox(
                loc.getX() - 0.25, loc.getY() + 0.05, loc.getZ() - 0.25,
                loc.getX() + 0.25, loc.getY() + 1.75, loc.getZ() + 0.25
        );
        int minY = (int) Math.floor(playerBox.getMinY());
        int maxY = (int) Math.floor(playerBox.getMaxY());
        int bx = loc.getBlockX();
        int bz = loc.getBlockZ();
        for (int y = minY; y <= maxY; y++) {
            Block b = loc.getWorld().getBlockAt(bx, y, bz);
            if (b.isPassable()) continue;
            VoxelShape shape = b.getCollisionShape();
            if (shape.overlaps(playerBox.clone().shift(-bx, -y, -bz))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isHazard(Material m) {
        return m == Material.LAVA || m == Material.FIRE || m == Material.SOUL_FIRE
                || m == Material.MAGMA_BLOCK || m == Material.CACTUS || m == Material.WITHER_ROSE
                || m == Material.POWDER_SNOW || m == Material.SWEET_BERRY_BUSH
                || m == Material.CAMPFIRE || m == Material.SOUL_CAMPFIRE
                || m == Material.POINTED_DRIPSTONE;
    }

    // ---- History, Querying, and Icon Resolution ----

    public void recordHistory(UUID playerUuid, int warpId) {
        recentHistoryCache.compute(playerUuid, (k, existing) -> {
            List<Integer> list = existing != null ? new ArrayList<>(existing) : new ArrayList<>();
            list.remove(Integer.valueOf(warpId));
            list.add(0, warpId);
            if (list.size() > 60) list = new ArrayList<>(list.subList(0, 60));
            return list;
        });
        runAsync(() -> {
            try { database.recordHistory(playerUuid, warpId); } catch (SQLException ignored) {}
        });
    }

    public List<PlayerWarp> getRecentHistory(UUID playerUuid) {
        List<Integer> ids = recentHistoryCache.get(playerUuid);
        if (ids == null) {
            try {
                ids = database.getRecentHistoryWarpIds(playerUuid, 56);
                recentHistoryCache.put(playerUuid, ids);
            } catch (SQLException e) {
                ids = List.of();
            }
        }
        List<PlayerWarp> out = new ArrayList<>();
        for (int id : ids) {
            PlayerWarp w = byId.get(id);
            if (w != null) out.add(w);
        }
        return out;
    }

    public List<PlayerWarp> queryWarps(WarpCategory category, String searchQuery,
                                       UUID onlyOwner, UUID onlyFavouritedBy, WarpSort sort) {
        return queryWarps(category, searchQuery, onlyOwner, onlyFavouritedBy, sort, null,
                ever.green.warps.gui.WarpGuiHolder.WarpFilter.ALL);
    }

    public List<PlayerWarp> queryWarps(WarpCategory category, String searchQuery,
                                       UUID onlyOwner, UUID onlyFavouritedBy, WarpSort sort,
                                       Player viewer, ever.green.warps.gui.WarpGuiHolder.WarpFilter filter) {
        String q = (searchQuery == null || searchQuery.isBlank()) ? null : searchQuery.trim().toLowerCase(Locale.ROOT);
        boolean hideLocked = onlyOwner == null && onlyFavouritedBy == null
                && plugin.getConfig().getBoolean("general.hide-locked-warps", true);
        ever.green.warps.gui.WarpGuiHolder.WarpFilter effectiveFilter =
                filter != null ? filter : ever.green.warps.gui.WarpGuiHolder.WarpFilter.ALL;

        Map<Integer, Integer> searchScores = (q != null) ? new HashMap<>() : null;
        List<PlayerWarp> out = new ArrayList<>();
        for (PlayerWarp w : byId.values()) {
            if (hideLocked && w.isLocked()) continue;
            if (category != null && w.getCategory() != category) continue;
            if (onlyOwner != null && !w.isOwner(onlyOwner)) continue;
            if (onlyFavouritedBy != null && !w.isFavouritedBy(onlyFavouritedBy)) continue;
            if (effectiveFilter == ever.green.warps.gui.WarpGuiHolder.WarpFilter.ONLINE_OWNERS
                    && !hooks.isPlayerVisibleOnline(viewer, w.getOwnerUuid())) continue;
            if (q != null) {
                int score = scoreSearchMatch(w, q);
                if (score <= 0) continue;
                searchScores.put(w.getId(), score);
            }
            out.add(w);
        }

        WarpSort effective = sort != null ? sort : WarpSort.MONTHLY_VISITS;
        Comparator<PlayerWarp> sortCmp = switch (effective) {
            case MONTHLY_VISITS -> Comparator.comparingInt(PlayerWarp::getMonthlyVisits).reversed()
                    .thenComparing(Comparator.comparingInt(PlayerWarp::getVisits).reversed())
                    .thenComparing(PlayerWarp::getName, String.CASE_INSENSITIVE_ORDER);
            case VISITS -> Comparator.comparingInt(PlayerWarp::getVisits).reversed()
                    .thenComparing(PlayerWarp::getName, String.CASE_INSENSITIVE_ORDER);
            case RATING -> Comparator.comparingDouble(PlayerWarp::getAverageRating).reversed()
                    .thenComparing(Comparator.comparingInt(PlayerWarp::getRatingCount).reversed())
                    .thenComparing(Comparator.comparingInt(PlayerWarp::getVisits).reversed())
                    .thenComparing(PlayerWarp::getName, String.CASE_INSENSITIVE_ORDER);
            case FAVOURITES -> Comparator.comparingInt(PlayerWarp::getFavouriteCount).reversed()
                    .thenComparing(Comparator.comparingInt(PlayerWarp::getVisits).reversed())
                    .thenComparing(PlayerWarp::getName, String.CASE_INSENSITIVE_ORDER);
            case NEWEST -> Comparator.comparingLong(PlayerWarp::getCreatedAt).reversed()
                    .thenComparing(PlayerWarp::getName, String.CASE_INSENSITIVE_ORDER);
            case OLDEST -> Comparator.comparingLong(PlayerWarp::getCreatedAt)
                    .thenComparing(PlayerWarp::getName, String.CASE_INSENSITIVE_ORDER);
            case ALPHABETICAL -> Comparator.comparing(PlayerWarp::getName, String.CASE_INSENSITIVE_ORDER);
            case RANDOM -> null;
        };

        if (searchScores != null) {
            Comparator<PlayerWarp> scoreCmp = Comparator.comparingInt((PlayerWarp w) -> searchScores.getOrDefault(w.getId(), 0)).reversed();
            out.sort(sortCmp != null ? scoreCmp.thenComparing(sortCmp) : scoreCmp);
        } else if (sortCmp != null) {
            out.sort(sortCmp);
        } else {
            out.sort(Comparator.comparingInt(PlayerWarp::getId));
            Collections.shuffle(out, new Random(getPlayerShuffleSeed(viewer != null ? viewer.getUniqueId() : null)));
        }
        return out;
    }

    /**
     * Multi-word + fuzzy typo-tolerant search scoring:
     * Exact/prefix/substring matches always outrank fuzzy Levenshtein matches.
     */
    private static int scoreSearchMatch(PlayerWarp w, String q) {
        String name = w.getName().toLowerCase(Locale.ROOT);
        String owner = w.getOwnerName().toLowerCase(Locale.ROOT);
        String cat = w.getCategory().getDisplayName().toLowerCase(Locale.ROOT);
        String desc = w.getDescription() != null
                ? TextUtil.stripColors(w.getDescription()).toLowerCase(Locale.ROOT)
                : "";

        if (name.equals(q)) return 100;
        if (name.startsWith(q)) return 90;
        if (owner.equals(q)) return 85;
        if (name.contains(q)) return 80;
        if (owner.startsWith(q)) return 75;
        if (owner.contains(q)) return 70;
        if (desc.contains(q)) return 60;
        if (cat.contains(q)) return 55;

        // Multi-word AND matching (with per-token typo tolerance for words >= 4 chars)
        String[] tokens = q.split("\\s+");
        if (tokens.length > 1) {
            String combined = name + " " + owner + " " + cat + " " + desc;
            String[] words = combined.split("[^a-z0-9]+");
            int matched = 0;
            for (String tok : tokens) {
                if (tok.isEmpty()) continue;
                if (combined.contains(tok) || matchesFuzzyWord(words, tok)) {
                    matched++;
                }
            }
            if (matched == tokens.length) return 50;
        }

        // Single-term fuzzy typo match on warp name, owner, or description words
        if (q.length() >= 4) {
            int maxDist = q.length() >= 7 ? 2 : 1;
            if (damerauLevenshtein(name, q, maxDist) <= maxDist) return 40;
            if (damerauLevenshtein(owner, q, maxDist) <= maxDist) return 35;
            if (!desc.isEmpty() && matchesFuzzyWord(desc.split("[^a-z0-9]+"), q)) return 25;
        }
        return 0;
    }

    /**
     * Finds the best accessible warp matching a mistyped /w <name> command (prefix or fuzzy typo).
     * Never matches locked/banned/whitelisted warps the viewer cannot enter.
     */
    public Optional<PlayerWarp> findBestFuzzyWarp(Player viewer, String rawInput) {
        if (rawInput == null || rawInput.isBlank()) return Optional.empty();
        String q = rawInput.trim().toLowerCase(Locale.ROOT);
        if (q.length() < 3) return Optional.empty();

        // 1. Prefix match (prefer highest monthly+total visits if a clean prefix matches)
        List<PlayerWarp> prefixMatches = new ArrayList<>();
        for (PlayerWarp w : byId.values()) {
            if (viewer != null && checkAccess(viewer, w) != null) continue;
            if (w.getName().toLowerCase(Locale.ROOT).startsWith(q)) {
                prefixMatches.add(w);
            }
        }
        if (prefixMatches.size() == 1) {
            return Optional.of(prefixMatches.get(0));
        }

        // 2. Damerau-Levenshtein typo tolerance on warp name
        int maxDist = q.length() >= 7 ? 2 : 1;
        PlayerWarp best = null;
        int bestDist = maxDist + 1;
        for (PlayerWarp w : byId.values()) {
            if (viewer != null && checkAccess(viewer, w) != null) continue;
            String name = w.getName().toLowerCase(Locale.ROOT);
            int d = damerauLevenshtein(name, q, maxDist);
            if (d <= maxDist) {
                if (d < bestDist
                        || (d == bestDist && best != null
                            && (w.getMonthlyVisits() > best.getMonthlyVisits()
                                || (w.getMonthlyVisits() == best.getMonthlyVisits() && w.getVisits() > best.getVisits())))) {
                    bestDist = d;
                    best = w;
                }
            }
        }
        if (best != null) return Optional.of(best);

        // 3. If multiple prefix matches existed and no closer typo match, pick the most visited prefix match
        if (!prefixMatches.isEmpty()) {
            prefixMatches.sort(Comparator.comparingInt(PlayerWarp::getMonthlyVisits).reversed()
                    .thenComparing(Comparator.comparingInt(PlayerWarp::getVisits).reversed()));
            return Optional.of(prefixMatches.get(0));
        }
        return Optional.empty();
    }

    public List<String> getAllOwnerNames() {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (PlayerWarp w : byId.values()) {
            if (w.getOwnerName() != null && !w.getOwnerName().isBlank()) {
                names.add(w.getOwnerName());
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            names.add(p.getName());
        }
        return new ArrayList<>(names);
    }

    private static boolean matchesFuzzyWord(String[] words, String token) {
        if (token.length() < 4) return false;
        int maxDist = token.length() >= 7 ? 2 : 1;
        for (String word : words) {
            if (word.length() < 3) continue;
            if (Math.abs(word.length() - token.length()) > maxDist) continue;
            if (damerauLevenshtein(word, token, maxDist) <= maxDist) return true;
        }
        return false;
    }

    private static int damerauLevenshtein(String a, String b, int limit) {
        int lenA = a.length();
        int lenB = b.length();
        if (Math.abs(lenA - lenB) > limit) return limit + 1;
        int[][] dp = new int[lenA + 1][lenB + 1];
        for (int i = 0; i <= lenA; i++) dp[i][0] = i;
        for (int j = 0; j <= lenB; j++) dp[0][j] = j;
        for (int i = 1; i <= lenA; i++) {
            int rowMin = limit + 1;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= lenB; j++) {
                char cb = b.charAt(j - 1);
                int cost = (ca == cb) ? 0 : 1;
                int v = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && ca == b.charAt(j - 2) && a.charAt(i - 2) == cb) {
                    v = Math.min(v, dp[i - 2][j - 2] + 1);
                }
                dp[i][j] = v;
                if (v < rowMin) rowMin = v;
            }
            if (rowMin > limit) return limit + 1;
        }
        return dp[lenA][lenB];
    }

    // ---- Admin Read-Only Warp Audit (/w admin audit [days]) ----

    public void runAdminAudit(CommandSender sender, int inactiveDays) {
        int safeDays = Math.max(1, Math.min(3650, inactiveDays));
        long now = System.currentTimeMillis();
        long cutoff = now - (safeDays * 86_400_000L);

        List<PlayerWarp> missingWorlds = new ArrayList<>();
        List<PlayerWarp> unsafeLoaded = new ArrayList<>();
        List<PlayerWarp> inactiveOwners = new ArrayList<>();
        List<PlayerWarp> oldZeroVisits = new ArrayList<>();

        Map<UUID, Long> lastSeenCache = new HashMap<>();
        for (PlayerWarp w : byId.values()) {
            org.bukkit.World world = Bukkit.getWorld(w.getWorld());
            if (world == null) {
                missingWorlds.add(w);
            } else {
                if (w.getY() < world.getMinHeight() + 1) {
                    unsafeLoaded.add(w);
                } else {
                    int cx = ((int) Math.floor(w.getX())) >> 4;
                    int cz = ((int) Math.floor(w.getZ())) >> 4;
                    if (world.isChunkLoaded(cx, cz) && !isLocationSafe(w)) {
                        unsafeLoaded.add(w);
                    }
                }
            }

            long lastSeen = lastSeenCache.computeIfAbsent(w.getOwnerUuid(), u -> {
                Player online = Bukkit.getPlayer(u);
                if (online != null && online.isOnline()) return now;
                OfflinePlayer op = Bukkit.getOfflinePlayer(u);
                return op.getLastSeen();
            });
            if (lastSeen > 0 && lastSeen < cutoff) {
                inactiveOwners.add(w);
            }
            if (w.getVisits() == 0 && w.getCreatedAt() > 0 && w.getCreatedAt() < cutoff) {
                oldZeroVisits.add(w);
            }
        }

        String base = "/" + plugin.getBaseCommand();
        sender.sendMessage(TextUtil.color("&8• &#48ab76EvergreenWarps Audit &8(&f" + byId.size() + " warps, >" + safeDays + "d inactive&8) •"));
        sender.sendMessage(TextUtil.color("&7• Missing/unloaded worlds: " + (missingWorlds.isEmpty() ? "&#48ab760" : "&c" + missingWorlds.size())));
        sender.sendMessage(TextUtil.color("&7• Unsafe (loaded/void): " + (unsafeLoaded.isEmpty() ? "&#48ab760" : "&e" + unsafeLoaded.size())));
        sender.sendMessage(TextUtil.color("&7• Inactive owners (>" + safeDays + "d): &#7db597" + inactiveOwners.size()));
        sender.sendMessage(TextUtil.color("&7• Old 0-visit warps (>" + safeDays + "d): &#7db597" + oldZeroVisits.size()));
        sender.sendMessage(TextUtil.color("&7• Hidden from web map: &#7db597" + byId.values().stream().filter(PlayerWarp::isHiddenOnMap).count()));

        sendAuditSample(sender, "Missing world", missingWorlds, base);
        sendAuditSample(sender, "Unsafe", unsafeLoaded, base);
        inactiveOwners.sort(Comparator.comparingLong(w -> lastSeenCache.getOrDefault(w.getOwnerUuid(), 0L)));
        sendAuditSample(sender, "Oldest inactive", inactiveOwners, base);
    }

    private void sendAuditSample(CommandSender sender, String label, List<PlayerWarp> list, String base) {
        if (list.isEmpty()) return;
        Component line = TextUtil.color("&7  " + label + " samples: ");
        int shown = Math.min(6, list.size());
        for (int i = 0; i < shown; i++) {
            PlayerWarp w = list.get(i);
            if (i > 0) line = line.append(TextUtil.color("&8, "));
            line = line.append(TextUtil.color("&#7db597" + w.getName())
                    .hoverEvent(HoverEvent.showText(TextUtil.color("&#48ab76" + w.getName()
                            + "\n&7Owner: &f" + w.getOwnerName()
                            + "\n&7World: &f" + w.getWorld()
                            + "\n&7Visits: &f" + w.getVisits()
                            + "\n\n&#7db597Click here &fto inspect (/w info)")))
                    .clickEvent(ClickEvent.runCommand(base + " info " + w.getName())));
        }
        if (list.size() > shown) {
            line = line.append(TextUtil.color(" &8(+" + (list.size() - shown) + " more)"));
        }
        sender.sendMessage(line);
    }

    public ItemStack resolveBaseIcon(PlayerWarp warp) {
        ItemStack cached = warp.getCachedBaseIcon();
        if (cached != null) return cached.clone();

        ItemStack resolved = null;
        if (warp.getIconBytes() != null && warp.getIconBytes().length > 0) {
            try {
                ItemStack stack = ItemStack.deserializeBytes(warp.getIconBytes());
                if (stack != null && !stack.getType().isAir()) resolved = stack;
            } catch (Throwable ignored) {}
        }
        if (resolved == null && (warp.getLegacyIconBase64() != null || warp.getIconMaterial() != null)) {
            ItemStack legacy = TextUtil.deserializeLegacyIcon(warp.getLegacyIconBase64(), warp.getIconMaterial());
            if (legacy != null && !legacy.getType().isAir()) resolved = legacy;
        }
        if (resolved == null) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta skull) {
                CachedSkinTexture tex = skinTextureCache.get(warp.getOwnerUuid());
                if (tex == null) {
                    Player onlineOwner = Bukkit.getPlayer(warp.getOwnerUuid());
                    if (onlineOwner != null) {
                        cachePlayerSkin(onlineOwner);
                        tex = skinTextureCache.get(warp.getOwnerUuid());
                    }
                }
                if (tex != null && tex.value() != null && !tex.value().isBlank()) {
                    try {
                        com.destroystokyo.paper.profile.PlayerProfile profile =
                                Bukkit.createProfile(warp.getOwnerUuid(), warp.getOwnerName());
                        profile.setProperty(new com.destroystokyo.paper.profile.ProfileProperty(
                                "textures", tex.value(), tex.signature()));
                        skull.setPlayerProfile(profile);
                    } catch (Throwable ignored) {}
                    head.setItemMeta(skull);
                }
            }
            resolved = head;
        }
        warp.setCachedBaseIcon(resolved);
        return resolved.clone();
    }

    public void updateOwnerNameIfOnline(Player player) {
        for (PlayerWarp w : byId.values()) {
            if (w.isOwner(player.getUniqueId()) && !player.getName().equals(w.getOwnerName())) {
                w.setOwnerName(player.getName());
                saveWarpAsync(w);
            }
        }
        long cd = sponsorCooldowns.getOrDefault(player.getUniqueId(), 0L);
        runAsync(() -> {
            try { database.savePlayerMeta(player.getUniqueId(), player.getName(), cd); } catch (SQLException ignored) {}
        });
    }

    public void saveWarpAsync(PlayerWarp warp) {
        runAsync(() -> {
            try {
                database.updateWarp(warp);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Failed to save warp " + warp.getName(), e);
            }
        });
    }

    public void scheduleMapRefresh() {
        if (shuttingDown || !plugin.isEnabled()) return;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            if (shuttingDown || !plugin.isEnabled()) return;
            hooks.refreshMapMarkers(new ArrayList<>(byId.values()));
        });
    }

    private void runAsync(Runnable r) {
        if (!dbExecutor.isShutdown()) {
            dbExecutor.execute(r);
        } else {
            r.run();
        }
    }
}
