package ever.green.warps.storage;

import ever.green.warps.model.PlayerWarp;
import ever.green.warps.model.WarpCategory;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Lightweight, WAL-enabled SQLite database for EvergreenWarps.
 * Thread-safe via synchronized access on a single persistent connection.
 */
public class WarpDatabase implements AutoCloseable {

    private final File dbFile;
    private Connection connection;

    public WarpDatabase(File dbFile) {
        this.dbFile = dbFile;
    }

    public synchronized void init() throws SQLException {
        File parent = dbFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException ignored) {}

        connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL;");
            st.execute("PRAGMA foreign_keys=ON;");
            st.execute("PRAGMA synchronous=NORMAL;");

            st.execute("""
                CREATE TABLE IF NOT EXISTS warps (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL UNIQUE COLLATE NOCASE,
                    owner_uuid TEXT NOT NULL,
                    owner_name TEXT NOT NULL,
                    world TEXT NOT NULL,
                    x REAL NOT NULL,
                    y REAL NOT NULL,
                    z REAL NOT NULL,
                    yaw REAL NOT NULL,
                    pitch REAL NOT NULL,
                    description TEXT,
                    category TEXT NOT NULL DEFAULT 'others',
                    icon_material TEXT,
                    icon_bytes BLOB,
                    legacy_icon_base64 TEXT,
                    cost REAL NOT NULL DEFAULT 0.0,
                    locked INTEGER NOT NULL DEFAULT 0,
                    whitelist_enabled INTEGER NOT NULL DEFAULT 0,
                    hidden_on_map INTEGER NOT NULL DEFAULT 0,
                    password TEXT,
                    visits INTEGER NOT NULL DEFAULT 0,
                    monthly_visits INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL,
                    sponsor_slot INTEGER NOT NULL DEFAULT 0,
                    sponsor_started_at INTEGER NOT NULL DEFAULT 0,
                    sponsor_expires_at INTEGER NOT NULL DEFAULT 0,
                    sponsor_message TEXT
                );
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS warp_ratings (
                    warp_id INTEGER NOT NULL,
                    player_uuid TEXT NOT NULL,
                    stars INTEGER NOT NULL,
                    PRIMARY KEY (warp_id, player_uuid),
                    FOREIGN KEY (warp_id) REFERENCES warps(id) ON DELETE CASCADE
                );
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS warp_bans (
                    warp_id INTEGER NOT NULL,
                    player_uuid TEXT NOT NULL,
                    banned_at INTEGER NOT NULL DEFAULT 0,
                    reason TEXT,
                    PRIMARY KEY (warp_id, player_uuid),
                    FOREIGN KEY (warp_id) REFERENCES warps(id) ON DELETE CASCADE
                );
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS warp_whitelist (
                    warp_id INTEGER NOT NULL,
                    player_uuid TEXT NOT NULL,
                    PRIMARY KEY (warp_id, player_uuid),
                    FOREIGN KEY (warp_id) REFERENCES warps(id) ON DELETE CASCADE
                );
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS warp_favorites (
                    warp_id INTEGER NOT NULL,
                    player_uuid TEXT NOT NULL,
                    PRIMARY KEY (warp_id, player_uuid),
                    FOREIGN KEY (warp_id) REFERENCES warps(id) ON DELETE CASCADE
                );
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS warp_history (
                    player_uuid TEXT NOT NULL,
                    warp_id INTEGER NOT NULL,
                    visited_at INTEGER NOT NULL,
                    PRIMARY KEY (player_uuid, warp_id),
                    FOREIGN KEY (warp_id) REFERENCES warps(id) ON DELETE CASCADE
                );
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS player_meta (
                    player_uuid TEXT PRIMARY KEY,
                    player_name TEXT NOT NULL,
                    sponsor_cooldown_until INTEGER NOT NULL DEFAULT 0,
                    player_sort TEXT,
                    pending_expired_sponsor TEXT
                );
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS plugin_meta (
                    meta_key TEXT PRIMARY KEY,
                    meta_value TEXT NOT NULL
                );
            """);

            // Schema upgrade safeguards for existing DBs
            try {
                st.execute("ALTER TABLE warps ADD COLUMN monthly_visits INTEGER NOT NULL DEFAULT 0;");
            } catch (SQLException ignored) {}
            try {
                st.execute("ALTER TABLE warps ADD COLUMN hidden_on_map INTEGER NOT NULL DEFAULT 0;");
            } catch (SQLException ignored) {}
            try {
                st.execute("ALTER TABLE player_meta ADD COLUMN player_sort TEXT;");
            } catch (SQLException ignored) {}
            try {
                st.execute("ALTER TABLE player_meta ADD COLUMN pending_expired_sponsor TEXT;");
            } catch (SQLException ignored) {}

            st.execute("CREATE INDEX IF NOT EXISTS idx_warps_owner ON warps(owner_uuid);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_warps_category ON warps(category);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_history_player ON warp_history(player_uuid, visited_at DESC);");
        }
    }

    public synchronized Connection getConnection() {
        return connection;
    }

    public synchronized List<PlayerWarp> loadAllWarps() throws SQLException {
        Map<Integer, PlayerWarp> byId = new HashMap<>();
        List<PlayerWarp> list = new ArrayList<>();

        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM warps ORDER BY id ASC")) {
            while (rs.next()) {
                UUID ownerUuid;
                try {
                    ownerUuid = UUID.fromString(rs.getString("owner_uuid"));
                } catch (Exception e) {
                    continue;
                }
                PlayerWarp warp = new PlayerWarp(
                        rs.getInt("id"),
                        rs.getString("name"),
                        ownerUuid,
                        rs.getString("owner_name"),
                        rs.getString("world"),
                        rs.getDouble("x"),
                        rs.getDouble("y"),
                        rs.getDouble("z"),
                        rs.getFloat("yaw"),
                        rs.getFloat("pitch"),
                        rs.getString("description"),
                        WarpCategory.fromString(rs.getString("category")),
                        rs.getString("icon_material"),
                        rs.getBytes("icon_bytes"),
                        rs.getString("legacy_icon_base64"),
                        rs.getDouble("cost"),
                        rs.getInt("locked") != 0,
                        rs.getInt("whitelist_enabled") != 0,
                        rs.getString("password"),
                        rs.getInt("visits"),
                        rs.getInt("monthly_visits"),
                        rs.getLong("created_at")
                );
                int spSlot = rs.getInt("sponsor_slot");
                if (spSlot > 0) {
                    warp.setSponsor(spSlot, rs.getLong("sponsor_started_at"),
                            rs.getLong("sponsor_expires_at"), rs.getString("sponsor_message"));
                }
                try {
                    warp.setHiddenOnMap(rs.getInt("hidden_on_map") != 0);
                } catch (SQLException ignored) {}
                byId.put(warp.getId(), warp);
                list.add(warp);
            }
        }

        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT warp_id, player_uuid, stars FROM warp_ratings")) {
            while (rs.next()) {
                PlayerWarp w = byId.get(rs.getInt(1));
                if (w != null) {
                    try { w.putRating(UUID.fromString(rs.getString(2)), rs.getInt(3)); } catch (Exception ignored) {}
                }
            }
        }

        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT warp_id, player_uuid FROM warp_bans")) {
            while (rs.next()) {
                PlayerWarp w = byId.get(rs.getInt(1));
                if (w != null) {
                    try { w.addBan(UUID.fromString(rs.getString(2))); } catch (Exception ignored) {}
                }
            }
        }

        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT warp_id, player_uuid FROM warp_whitelist")) {
            while (rs.next()) {
                PlayerWarp w = byId.get(rs.getInt(1));
                if (w != null) {
                    try { w.addWhitelist(UUID.fromString(rs.getString(2))); } catch (Exception ignored) {}
                }
            }
        }

        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT warp_id, player_uuid FROM warp_favorites")) {
            while (rs.next()) {
                PlayerWarp w = byId.get(rs.getInt(1));
                if (w != null) {
                    try { w.addFavourite(UUID.fromString(rs.getString(2))); } catch (Exception ignored) {}
                }
            }
        }

        return list;
    }

    public synchronized Map<UUID, Long> loadSponsorCooldowns() throws SQLException {
        Map<UUID, Long> out = new HashMap<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT player_uuid, sponsor_cooldown_until FROM player_meta WHERE sponsor_cooldown_until > 0")) {
            while (rs.next()) {
                try {
                    out.put(UUID.fromString(rs.getString(1)), rs.getLong(2));
                } catch (Exception ignored) {}
            }
        }
        return out;
    }

    public synchronized Map<UUID, String> loadPlayerSorts() throws SQLException {
        Map<UUID, String> out = new HashMap<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT player_uuid, player_sort FROM player_meta WHERE player_sort IS NOT NULL AND player_sort != ''")) {
            while (rs.next()) {
                try {
                    out.put(UUID.fromString(rs.getString(1)), rs.getString(2));
                } catch (Exception ignored) {}
            }
        }
        return out;
    }

    public synchronized UUID findUuidByPlayerName(String name) throws SQLException {
        if (name == null || name.isBlank()) return null;
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT player_uuid FROM player_meta WHERE LOWER(player_name) = LOWER(?) LIMIT 1")) {
            ps.setString(1, name.trim());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    try { return UUID.fromString(rs.getString(1)); } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    public synchronized String findPlayerNameByUuid(UUID uuid) throws SQLException {
        if (uuid == null) return null;
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT player_name FROM player_meta WHERE player_uuid = ? LIMIT 1")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public synchronized int insertWarp(PlayerWarp warp) throws SQLException {
        String sql = """
            INSERT INTO warps (
                name, owner_uuid, owner_name, world, x, y, z, yaw, pitch,
                description, category, icon_material, icon_bytes, legacy_icon_base64,
                cost, locked, whitelist_enabled, hidden_on_map, password, visits, monthly_visits, created_at,
                sponsor_slot, sponsor_started_at, sponsor_expires_at, sponsor_message
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
        try (PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bindWarpFields(ps, warp);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    int id = keys.getInt(1);
                    warp.setId(id);
                    return id;
                }
            }
        }
        return warp.getId();
    }

    public synchronized void updateWarp(PlayerWarp warp) throws SQLException {
        String sql = """
            UPDATE warps SET
                name=?, owner_uuid=?, owner_name=?, world=?, x=?, y=?, z=?, yaw=?, pitch=?,
                description=?, category=?, icon_material=?, icon_bytes=?, legacy_icon_base64=?,
                cost=?, locked=?, whitelist_enabled=?, hidden_on_map=?, password=?, visits=?, monthly_visits=?, created_at=?,
                sponsor_slot=?, sponsor_started_at=?, sponsor_expires_at=?, sponsor_message=?
            WHERE id=?
        """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            bindWarpFields(ps, warp);
            ps.setInt(27, warp.getId());
            ps.executeUpdate();
        }
    }

    private void bindWarpFields(PreparedStatement ps, PlayerWarp warp) throws SQLException {
        ps.setString(1, warp.getName());
        ps.setString(2, warp.getOwnerUuid().toString());
        ps.setString(3, warp.getOwnerName());
        ps.setString(4, warp.getWorld());
        ps.setDouble(5, warp.getX());
        ps.setDouble(6, warp.getY());
        ps.setDouble(7, warp.getZ());
        ps.setFloat(8, warp.getYaw());
        ps.setFloat(9, warp.getPitch());
        setNullableString(ps, 10, warp.getDescription());
        ps.setString(11, warp.getCategory().getId());
        setNullableString(ps, 12, warp.getIconMaterial());
        if (warp.getIconBytes() != null) ps.setBytes(13, warp.getIconBytes()); else ps.setNull(13, Types.BLOB);
        setNullableString(ps, 14, warp.getLegacyIconBase64());
        ps.setDouble(15, warp.getCost());
        ps.setInt(16, warp.isLocked() ? 1 : 0);
        ps.setInt(17, warp.isWhitelistEnabled() ? 1 : 0);
        ps.setInt(18, warp.isHiddenOnMap() ? 1 : 0);
        setNullableString(ps, 19, warp.getPassword());
        ps.setInt(20, warp.getVisits());
        ps.setInt(21, warp.getMonthlyVisits());
        ps.setLong(22, warp.getCreatedAt());
        ps.setInt(23, warp.getSponsorSlot());
        ps.setLong(24, warp.getSponsorStartedAt());
        ps.setLong(25, warp.getSponsorExpiresAt());
        setNullableString(ps, 26, warp.getSponsorMessage());
    }

    private static void setNullableString(PreparedStatement ps, int idx, String val) throws SQLException {
        if (val == null || val.isEmpty()) ps.setNull(idx, Types.VARCHAR);
        else ps.setString(idx, val);
    }

    public synchronized void deleteWarp(int warpId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM warps WHERE id=?")) {
            ps.setInt(1, warpId);
            ps.executeUpdate();
        }
    }

    public synchronized void setRating(int warpId, UUID playerUuid, int stars) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR REPLACE INTO warp_ratings (warp_id, player_uuid, stars) VALUES (?, ?, ?)")) {
            ps.setInt(1, warpId);
            ps.setString(2, playerUuid.toString());
            ps.setInt(3, stars);
            ps.executeUpdate();
        }
    }

    public synchronized void deleteRating(int warpId, UUID playerUuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM warp_ratings WHERE warp_id=? AND player_uuid=?")) {
            ps.setInt(1, warpId);
            ps.setString(2, playerUuid.toString());
            ps.executeUpdate();
        }
    }

    public synchronized void addBan(int warpId, UUID playerUuid, String reason) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR REPLACE INTO warp_bans (warp_id, player_uuid, banned_at, reason) VALUES (?, ?, ?, ?)")) {
            ps.setInt(1, warpId);
            ps.setString(2, playerUuid.toString());
            ps.setLong(3, System.currentTimeMillis());
            setNullableString(ps, 4, reason);
            ps.executeUpdate();
        }
    }

    public synchronized void removeBan(int warpId, UUID playerUuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM warp_bans WHERE warp_id=? AND player_uuid=?")) {
            ps.setInt(1, warpId);
            ps.setString(2, playerUuid.toString());
            ps.executeUpdate();
        }
    }

    public synchronized void addWhitelist(int warpId, UUID playerUuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR IGNORE INTO warp_whitelist (warp_id, player_uuid) VALUES (?, ?)")) {
            ps.setInt(1, warpId);
            ps.setString(2, playerUuid.toString());
            ps.executeUpdate();
        }
    }

    public synchronized void removeWhitelist(int warpId, UUID playerUuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM warp_whitelist WHERE warp_id=? AND player_uuid=?")) {
            ps.setInt(1, warpId);
            ps.setString(2, playerUuid.toString());
            ps.executeUpdate();
        }
    }

    public synchronized void addFavourite(int warpId, UUID playerUuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR IGNORE INTO warp_favorites (warp_id, player_uuid) VALUES (?, ?)")) {
            ps.setInt(1, warpId);
            ps.setString(2, playerUuid.toString());
            ps.executeUpdate();
        }
    }

    public synchronized void removeFavourite(int warpId, UUID playerUuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM warp_favorites WHERE warp_id=? AND player_uuid=?")) {
            ps.setInt(1, warpId);
            ps.setString(2, playerUuid.toString());
            ps.executeUpdate();
        }
    }

    public synchronized void recordHistory(UUID playerUuid, int warpId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR REPLACE INTO warp_history (player_uuid, warp_id, visited_at) VALUES (?, ?, ?)")) {
            ps.setString(1, playerUuid.toString());
            ps.setInt(2, warpId);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        }
    }

    public synchronized List<Integer> getRecentHistoryWarpIds(UUID playerUuid, int limit) throws SQLException {
        List<Integer> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT warp_id FROM warp_history WHERE player_uuid=? ORDER BY visited_at DESC LIMIT ?")) {
            ps.setString(1, playerUuid.toString());
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getInt(1));
            }
        }
        return out;
    }

    public synchronized void savePlayerMeta(UUID playerUuid, String name, long sponsorCooldownUntil) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO player_meta (player_uuid, player_name, sponsor_cooldown_until)
                VALUES (?, ?, ?)
                ON CONFLICT(player_uuid) DO UPDATE SET
                    player_name = excluded.player_name,
                    sponsor_cooldown_until = excluded.sponsor_cooldown_until
                """)) {
            ps.setString(1, playerUuid.toString());
            ps.setString(2, name != null ? name : "Unknown");
            ps.setLong(3, sponsorCooldownUntil);
            ps.executeUpdate();
        }
    }

    public synchronized void savePlayerSort(UUID playerUuid, String name, String sortName) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO player_meta (player_uuid, player_name, sponsor_cooldown_until, player_sort)
                VALUES (?, ?, 0, ?)
                ON CONFLICT(player_uuid) DO UPDATE SET
                    player_name = excluded.player_name,
                    player_sort = excluded.player_sort
                """)) {
            ps.setString(1, playerUuid.toString());
            ps.setString(2, name != null ? name : "Unknown");
            ps.setString(3, sortName);
            ps.executeUpdate();
        }
    }

    public synchronized void savePendingExpiredSponsor(UUID playerUuid, String name, String warpName) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO player_meta (player_uuid, player_name, sponsor_cooldown_until, pending_expired_sponsor)
                VALUES (?, ?, 0, ?)
                ON CONFLICT(player_uuid) DO UPDATE SET
                    player_name = excluded.player_name,
                    pending_expired_sponsor = excluded.pending_expired_sponsor
                """)) {
            ps.setString(1, playerUuid.toString());
            ps.setString(2, name != null ? name : "Unknown");
            setNullableString(ps, 3, warpName);
            ps.executeUpdate();
        }
    }

    public synchronized String consumePendingExpiredSponsor(UUID playerUuid) throws SQLException {
        String found = null;
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT pending_expired_sponsor FROM player_meta WHERE player_uuid = ? LIMIT 1")) {
            ps.setString(1, playerUuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) found = rs.getString(1);
            }
        }
        if (found != null && !found.isBlank()) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE player_meta SET pending_expired_sponsor = NULL WHERE player_uuid = ?")) {
                ps.setString(1, playerUuid.toString());
                ps.executeUpdate();
            }
            return found;
        }
        return null;
    }

    public synchronized void resetAllMonthlyVisits() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.executeUpdate("UPDATE warps SET monthly_visits = 0;");
        }
    }

    public synchronized String getMeta(String key) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT meta_value FROM plugin_meta WHERE meta_key=?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public synchronized void setMeta(String key, String value) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR REPLACE INTO plugin_meta (meta_key, meta_value) VALUES (?, ?)")) {
            ps.setString(1, key);
            ps.setString(2, value != null ? value : "");
            ps.executeUpdate();
        }
    }

    @Override
    public synchronized void close() {
        if (connection != null) {
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA wal_checkpoint(TRUNCATE);");
            } catch (SQLException ignored) {}
            try {
                connection.close();
            } catch (SQLException ignored) {}
            connection = null;
        }
    }
}
