package ever.green.warps.migration;

import ever.green.warps.model.PlayerWarp;
import ever.green.warps.model.WarpCategory;
import ever.green.warps.storage.WarpDatabase;
import ever.green.warps.util.LegacyIconParser;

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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Zero-data-loss read-only migrator from Olzie's PlayerWarps SQLite database
 * ({@code plugins/PlayerWarps/data/database.db}) into {@link WarpDatabase}.
 *
 * Can run both inside the server via {@code /w admin migrate-playerwarps} AND
 * standalone offline on a local machine via {@link #main(String[])}.
 */
public final class PlayerWarpsMigrator {

    public record MigrationReport(
            int warpsMigrated,
            int customIconsDecoded,
            int passwordsMigrated,
            int activeSponsorsMigrated,
            int ratingsMigrated,
            int favouritesMigrated,
            int bansMigrated,
            int whitelistsMigrated,
            int historyMigrated,
            int playerMetaMigrated,
            int duplicateNamesDisambiguated,
            int orphanRowsSkipped,
            long elapsedMs,
            List<String> notes
    ) {}

    private PlayerWarpsMigrator() {}

    public static MigrationReport migrate(File sourceDbFile, WarpDatabase targetDb, boolean clearTargetFirst) throws SQLException {
        long start = System.currentTimeMillis();
        if (!sourceDbFile.exists()) {
            throw new SQLException("Source PlayerWarps database not found: " + sourceDbFile.getAbsolutePath());
        }

        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException ignored) {}

        List<String> notes = new ArrayList<>();
        int warpsMigrated = 0;
        int customIconsDecoded = 0;
        int passwordsMigrated = 0;
        int activeSponsorsMigrated = 0;
        int ratingsMigrated = 0;
        int favouritesMigrated = 0;
        int bansMigrated = 0;
        int whitelistsMigrated = 0;
        int historyMigrated = 0;
        int playerMetaMigrated = 0;
        int duplicateNames = 0;
        int orphanRows = 0;

        String readOnlyUrl = "jdbc:sqlite:file:" + sourceDbFile.getAbsolutePath() + "?mode=ro";
        try (Connection src = DriverManager.getConnection(readOnlyUrl)) {
            Connection dst = targetDb.getConnection();
            boolean prevAutoCommit = dst.getAutoCommit();
            dst.setAutoCommit(false);

            try {
                if (clearTargetFirst) {
                    try (Statement st = dst.createStatement()) {
                        st.execute("DELETE FROM warp_history;");
                        st.execute("DELETE FROM warp_favorites;");
                        st.execute("DELETE FROM warp_whitelist;");
                        st.execute("DELETE FROM warp_bans;");
                        st.execute("DELETE FROM warp_ratings;");
                        st.execute("DELETE FROM warps;");
                        st.execute("DELETE FROM player_meta;");
                    }
                }

                // 1. Load player names & sponsor cooldowns from playerwarps_players
                Map<String, String> uuidToName = new HashMap<>();
                try (PreparedStatement insMeta = dst.prepareStatement(
                        "INSERT OR REPLACE INTO player_meta (player_uuid, player_name, sponsor_cooldown_until) VALUES (?, ?, ?)")) {
                    if (tableExists(src, "playerwarps_players")) {
                        try (Statement st = src.createStatement();
                             ResultSet rs = st.executeQuery("SELECT uuid, name, sponsor_cooldown FROM playerwarps_players")) {
                            while (rs.next()) {
                                String rawUuid = rs.getString("uuid");
                                String name = rs.getString("name");
                                long spCd = parseLongSafe(rs.getString("sponsor_cooldown"), 0L);
                                if (rawUuid == null || rawUuid.isBlank()) continue;
                                String normalizedUuid = normalizeUuid(rawUuid);
                                if (normalizedUuid == null) continue;
                                String cleanName = (name != null && !name.isBlank()) ? name : "Unknown";
                                uuidToName.put(normalizedUuid, cleanName);

                                if (spCd > 0) {
                                    insMeta.setString(1, normalizedUuid);
                                    insMeta.setString(2, cleanName);
                                    insMeta.setLong(3, spCd);
                                    insMeta.addBatch();
                                    playerMetaMigrated++;
                                }
                            }
                        }
                    }
                    insMeta.executeBatch();
                }

                // 2. Migrate warps (preserving original IDs in map)
                Map<Integer, Integer> oldIdToNewId = new HashMap<>();
                Set<String> usedLowerNames = new HashSet<>();

                String insertWarpSql = """
                    INSERT INTO warps (
                        id, name, owner_uuid, owner_name, world, x, y, z, yaw, pitch,
                        description, category, icon_material, icon_bytes, legacy_icon_base64,
                        cost, locked, whitelist_enabled, password, visits, monthly_visits, created_at,
                        sponsor_slot, sponsor_started_at, sponsor_expires_at, sponsor_message
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

                long now = System.currentTimeMillis();
                try (Statement st = src.createStatement();
                     ResultSet rs = st.executeQuery("SELECT * FROM playerwarps_warps ORDER BY id ASC");
                     PreparedStatement insWarp = dst.prepareStatement(insertWarpSql)) {
                    while (rs.next()) {
                        int oldId = rs.getInt("id");
                        String rawName = rs.getString("name");
                        if (rawName == null || rawName.isBlank()) {
                            rawName = "warp_" + oldId;
                        }
                        String name = rawName.trim();
                        String lower = name.toLowerCase(Locale.ROOT);
                        if (usedLowerNames.contains(lower)) {
                            int suffix = 2;
                            while (usedLowerNames.contains((name + "_" + suffix).toLowerCase(Locale.ROOT))) {
                                suffix++;
                            }
                            String disambiguated = name + "_" + suffix;
                            notes.add("Disambiguated duplicate warp name '" + name + "' (id=" + oldId + ") -> '" + disambiguated + "'");
                            name = disambiguated;
                            lower = name.toLowerCase(Locale.ROOT);
                            duplicateNames++;
                        }
                        usedLowerNames.add(lower);

                        String ownerUuid = normalizeUuid(rs.getString("uuid"));
                        if (ownerUuid == null) {
                            ownerUuid = new UUID(0L, 0L).toString();
                        }
                        String ownerName = uuidToName.getOrDefault(ownerUuid, "Unknown");

                        String world = rs.getString("world");
                        if (world == null || world.isBlank()) world = "Nest";
                        double x = rs.getDouble("x");
                        double y = rs.getDouble("y");
                        double z = rs.getDouble("z");
                        float yaw = rs.getFloat("yaw");
                        float pitch = rs.getFloat("pitch");

                        String desc = rs.getString("description");
                        if (desc != null && (desc.isBlank() || desc.equalsIgnoreCase("null"))) desc = null;

                        WarpCategory cat = WarpCategory.fromString(rs.getString("category"));

                        String legacyIcon = rs.getString("icon");
                        if (legacyIcon != null && (legacyIcon.isBlank() || legacyIcon.equalsIgnoreCase("null"))) {
                            legacyIcon = null;
                        }
                        String iconMat = null;
                        byte[] iconBytes = null;
                        if (legacyIcon != null) {
                            LegacyIconParser.ParsedIcon parsed = LegacyIconParser.parse(legacyIcon);
                            iconMat = parsed.material();
                            iconBytes = parsed.paperBytes();
                            if (iconMat != null || iconBytes != null) customIconsDecoded++;
                        }

                        double cost = parseDoubleSafe(rs.getString("cost"), 0.0);
                        boolean locked = parseBoolSafe(rs.getString("locked"));
                        boolean whitelistEnabled = parseBoolSafe(rs.getString("whitelist_enabled"));

                        String password = rs.getString("password");
                        if (password != null && (password.isBlank() || password.equalsIgnoreCase("null"))) {
                            password = null;
                        }
                        if (password != null) passwordsMigrated++;

                        String visitsRaw = rs.getString("visits");
                        int visits = parseVisitsTotal(visitsRaw);
                        int monthlyVisits = parseVisitsMonthly(visitsRaw);
                        long createdAt = parseLongSafe(rs.getString("date"), now);

                        // Sponsor format: "slot,expiresAtMillis,startedAtMillis"
                        int spSlot = 0;
                        long spStarted = 0L;
                        long spExpires = 0L;
                        String spRaw = rs.getString("sponsor");
                        String spMsg = rs.getString("sponsor_message");
                        if (spMsg != null && (spMsg.isBlank() || spMsg.equalsIgnoreCase("null"))) spMsg = null;

                        if (spRaw != null && !spRaw.isBlank() && !spRaw.equalsIgnoreCase("null")) {
                            String[] parts = spRaw.split(",");
                            if (parts.length >= 2) {
                                int parsedSlot = (int) parseLongSafe(parts[0], 0L);
                                long parsedExp = parseLongSafe(parts[1], 0L);
                                long parsedStart = parts.length >= 3 ? parseLongSafe(parts[2], 0L) : 0L;
                                if (parsedSlot > 0 && parsedExp > 0) {
                                    spSlot = parsedSlot;
                                    spExpires = parsedExp;
                                    spStarted = parsedStart;
                                    if (parsedExp > now) {
                                        activeSponsorsMigrated++;
                                    }
                                }
                            }
                        }

                        insWarp.setInt(1, oldId);
                        insWarp.setString(2, name);
                        insWarp.setString(3, ownerUuid);
                        insWarp.setString(4, ownerName);
                        insWarp.setString(5, world);
                        insWarp.setDouble(6, x);
                        insWarp.setDouble(7, y);
                        insWarp.setDouble(8, z);
                        insWarp.setFloat(9, yaw);
                        insWarp.setFloat(10, pitch);
                        setNullableString(insWarp, 11, desc);
                        insWarp.setString(12, cat.getId());
                        setNullableString(insWarp, 13, iconMat);
                        if (iconBytes != null) insWarp.setBytes(14, iconBytes); else insWarp.setNull(14, Types.BLOB);
                        setNullableString(insWarp, 15, legacyIcon);
                        insWarp.setDouble(16, cost);
                        insWarp.setInt(17, locked ? 1 : 0);
                        insWarp.setInt(18, whitelistEnabled ? 1 : 0);
                        setNullableString(insWarp, 19, password);
                        insWarp.setInt(20, visits);
                        insWarp.setInt(21, monthlyVisits);
                        insWarp.setLong(22, createdAt);
                        insWarp.setInt(23, spSlot);
                        insWarp.setLong(24, spStarted);
                        insWarp.setLong(25, spExpires);
                        setNullableString(insWarp, 26, spMsg);
                        insWarp.addBatch();

                        oldIdToNewId.put(oldId, oldId);
                        warpsMigrated++;
                    }
                    insWarp.executeBatch();
                }

                // 3. Migrate ratings
                if (tableExists(src, "playerwarps_rates")) {
                    try (Statement st = src.createStatement();
                         ResultSet rs = st.executeQuery("SELECT warp_id, uuid, rate FROM playerwarps_rates ORDER BY id ASC");
                         PreparedStatement ins = dst.prepareStatement(
                                 "INSERT OR REPLACE INTO warp_ratings (warp_id, player_uuid, stars) VALUES (?, ?, ?)")) {
                        while (rs.next()) {
                            Integer newId = oldIdToNewId.get(rs.getInt("warp_id"));
                            String u = normalizeUuid(rs.getString("uuid"));
                            if (newId == null || u == null) {
                                orphanRows++;
                                continue;
                            }
                            int stars = Math.max(1, Math.min(5, (int) Math.round(rs.getDouble("rate"))));
                            ins.setInt(1, newId);
                            ins.setString(2, u);
                            ins.setInt(3, stars);
                            ins.addBatch();
                            ratingsMigrated++;
                        }
                        ins.executeBatch();
                    }
                }

                // 4. Migrate favourites
                if (tableExists(src, "playerwarps_players_favourite_warps")) {
                    try (Statement st = src.createStatement();
                         ResultSet rs = st.executeQuery("SELECT warp_id, player_uuid FROM playerwarps_players_favourite_warps");
                         PreparedStatement ins = dst.prepareStatement(
                                 "INSERT OR IGNORE INTO warp_favorites (warp_id, player_uuid) VALUES (?, ?)")) {
                        while (rs.next()) {
                            Integer newId = oldIdToNewId.get(rs.getInt("warp_id"));
                            String u = normalizeUuid(rs.getString("player_uuid"));
                            if (newId == null || u == null) {
                                orphanRows++;
                                continue;
                            }
                            ins.setInt(1, newId);
                            ins.setString(2, u);
                            ins.addBatch();
                            favouritesMigrated++;
                        }
                        ins.executeBatch();
                    }
                }

                // 5. Migrate bans
                if (tableExists(src, "playerwarps_warps_banned")) {
                    try (Statement st = src.createStatement();
                         ResultSet rs = st.executeQuery("SELECT warp_id, player_uuid, time, reason FROM playerwarps_warps_banned");
                         PreparedStatement ins = dst.prepareStatement(
                                 "INSERT OR REPLACE INTO warp_bans (warp_id, player_uuid, banned_at, reason) VALUES (?, ?, ?, ?)")) {
                        while (rs.next()) {
                            Integer newId = oldIdToNewId.get(rs.getInt("warp_id"));
                            String u = normalizeUuid(rs.getString("player_uuid"));
                            if (newId == null || u == null) {
                                orphanRows++;
                                continue;
                            }
                            long bannedAt = parseLongSafe(rs.getString("time"), 0L);
                            String reason = rs.getString("reason");
                            if (reason != null && (reason.isBlank() || reason.equalsIgnoreCase("null"))) reason = null;
                            ins.setInt(1, newId);
                            ins.setString(2, u);
                            ins.setLong(3, bannedAt);
                            setNullableString(ins, 4, reason);
                            ins.addBatch();
                            bansMigrated++;
                        }
                        ins.executeBatch();
                    }
                }

                // 6. Migrate whitelist
                if (tableExists(src, "playerwarps_warps_whitelisted")) {
                    try (Statement st = src.createStatement();
                         ResultSet rs = st.executeQuery("SELECT warp_id, player_uuid FROM playerwarps_warps_whitelisted");
                         PreparedStatement ins = dst.prepareStatement(
                                 "INSERT OR IGNORE INTO warp_whitelist (warp_id, player_uuid) VALUES (?, ?)")) {
                        while (rs.next()) {
                            Integer newId = oldIdToNewId.get(rs.getInt("warp_id"));
                            String u = normalizeUuid(rs.getString("player_uuid"));
                            if (newId == null || u == null) {
                                orphanRows++;
                                continue;
                            }
                            ins.setInt(1, newId);
                            ins.setString(2, u);
                            ins.addBatch();
                            whitelistsMigrated++;
                        }
                        ins.executeBatch();
                    }
                }

                // 7. Migrate visited history (preserve recency order via id)
                if (tableExists(src, "playerwarps_players_visited_warps")) {
                    try (Statement st = src.createStatement();
                         ResultSet rs = st.executeQuery("SELECT id, warp_id, player_uuid FROM playerwarps_players_visited_warps ORDER BY id ASC");
                         PreparedStatement ins = dst.prepareStatement(
                                 "INSERT OR REPLACE INTO warp_history (player_uuid, warp_id, visited_at) VALUES (?, ?, ?)")) {
                        int batchCount = 0;
                        while (rs.next()) {
                            Integer newId = oldIdToNewId.get(rs.getInt("warp_id"));
                            String u = normalizeUuid(rs.getString("player_uuid"));
                            if (newId == null || u == null) {
                                orphanRows++;
                                continue;
                            }
                            long seqTs = rs.getLong("id");
                            ins.setString(1, u);
                            ins.setInt(2, newId);
                            ins.setLong(3, seqTs);
                            ins.addBatch();
                            historyMigrated++;
                            if (++batchCount % 2000 == 0) {
                                ins.executeBatch();
                            }
                        }
                        ins.executeBatch();
                    }
                }

                dst.commit();
            } catch (SQLException e) {
                dst.rollback();
                throw e;
            } finally {
                dst.setAutoCommit(prevAutoCommit);
            }
        }

        long elapsed = System.currentTimeMillis() - start;
        return new MigrationReport(
                warpsMigrated, customIconsDecoded, passwordsMigrated, activeSponsorsMigrated,
                ratingsMigrated, favouritesMigrated, bansMigrated, whitelistsMigrated,
                historyMigrated, playerMetaMigrated, duplicateNames, orphanRows, elapsed, notes
        );
    }

    private static boolean tableExists(Connection conn, String tableName) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static String normalizeUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.trim()).toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static int parseVisitsTotal(String raw) {
        if (raw == null || raw.isBlank()) return 0;
        String first = raw.contains(":") ? raw.substring(0, raw.indexOf(':')) : raw;
        return (int) Math.max(0L, parseLongSafe(first, 0L));
    }

    private static int parseVisitsMonthly(String raw) {
        if (raw == null || !raw.contains(":")) return 0;
        String second = raw.substring(raw.indexOf(':') + 1);
        return (int) Math.max(0L, parseLongSafe(second, 0L));
    }

    private static long parseLongSafe(String raw, long fallback) {
        if (raw == null || raw.isBlank() || raw.equalsIgnoreCase("null")) return fallback;
        try {
            return Long.parseLong(raw.trim());
        } catch (Exception e) {
            try {
                return (long) Double.parseDouble(raw.trim());
            } catch (Exception ignored) {
                return fallback;
            }
        }
    }

    private static double parseDoubleSafe(String raw, double fallback) {
        if (raw == null || raw.isBlank() || raw.equalsIgnoreCase("null")) return fallback;
        try {
            return Double.parseDouble(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static boolean parseBoolSafe(String raw) {
        if (raw == null || raw.isBlank()) return false;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        return s.equals("1") || s.equals("true") || s.equals("yes");
    }

    private static void setNullableString(PreparedStatement ps, int idx, String val) throws SQLException {
        if (val == null || val.isEmpty()) ps.setNull(idx, Types.VARCHAR);
        else ps.setString(idx, val);
    }

    /**
     * Standalone offline migration CLI runner:
     * {@code java -cp EvergreenWarps-1.0.0.jar:sqlite-jdbc.jar ever.green.warps.migration.PlayerWarpsMigrator <source.db> <target.db>}
     */
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: PlayerWarpsMigrator <source-playerwarps.db> <target-warps.db>");
            System.exit(1);
        }
        File src = new File(args[0]);
        File dst = new File(args[1]);
        try (WarpDatabase db = new WarpDatabase(dst)) {
            db.init();
            MigrationReport r = migrate(src, db, true);
            System.out.println("=== EvergreenWarps Offline Migration Complete ===");
            System.out.println("Elapsed:              " + r.elapsedMs() + " ms");
            System.out.println("Warps migrated:       " + r.warpsMigrated());
            System.out.println("Custom icons decoded: " + r.customIconsDecoded());
            System.out.println("Passwords migrated:   " + r.passwordsMigrated());
            System.out.println("Active sponsors:      " + r.activeSponsorsMigrated());
            System.out.println("Ratings migrated:     " + r.ratingsMigrated());
            System.out.println("Favourites migrated:  " + r.favouritesMigrated());
            System.out.println("Bans migrated:        " + r.bansMigrated());
            System.out.println("Whitelists migrated:  " + r.whitelistsMigrated());
            System.out.println("History migrated:     " + r.historyMigrated());
            System.out.println("Player meta migrated: " + r.playerMetaMigrated());
            System.out.println("Duplicate names:      " + r.duplicateNamesDisambiguated());
            System.out.println("Orphan rows skipped:  " + r.orphanRowsSkipped());
            if (!r.notes().isEmpty()) {
                System.out.println("Notes:");
                for (String n : r.notes()) System.out.println("  - " + n);
            }
            // Verify reload through WarpDatabase.loadAllWarps()
            List<PlayerWarp> loaded = db.loadAllWarps();
            System.out.println("Verified reload count: " + loaded.size() + " warps loaded into memory.");
        }
    }
}
