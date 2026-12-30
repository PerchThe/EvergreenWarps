package ever.green.warps.util;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Pure-Java (no Bukkit/Adventure dependency) parser for Olzie PlayerWarps' legacy
 * Base64-serialized ItemStack column. Handles BOTH:
 * 1. Modern Paper format: Map[] containing {"paper": byte[]} (exact ItemStack.serializeAsBytes() GZIP NBT)
 * 2. Legacy Bukkit format: Map[] containing {"type": "MATERIAL", "meta": ...}
 */
public final class LegacyIconParser {

    public record ParsedIcon(String material, byte[] paperBytes) {}

    // In Java ObjectInputStream: TC_STRING (0x74) + 2-byte length (0x00 0x04) + "type" + TC_STRING (0x74) + 2-byte len + VALUE
    private static final Pattern LEGACY_TYPE_PATTERN = Pattern.compile("t\\x00\\x04typet\\x00.([A-Z][A-Z0-9_]{1,40})");
    private static final Pattern NBT_ID_PATTERN = Pattern.compile("minecraft:([a-z0-9_]+)");

    private LegacyIconParser() {}

    public static ParsedIcon parse(String base64) {
        if (base64 == null || base64.isBlank()) return new ParsedIcon(null, null);
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(base64.trim());
        } catch (Throwable t) {
            return new ParsedIcon(null, null);
        }

        // 1. Try clean Java ObjectInputStream deserialization (succeeds for all 284 modern Paper icons!)
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(decoded))) {
            Object obj = ois.readObject();
            byte[] paperBytes = findPaperBytes(obj);
            if (paperBytes != null && paperBytes.length > 0) {
                String mat = extractMaterialFromPaperBytes(paperBytes);
                return new ParsedIcon(mat, paperBytes);
            }
            String mat = findTypeInObject(obj);
            if (mat != null) {
                return new ParsedIcon(mat.toUpperCase(Locale.ROOT), null);
            }
        } catch (Throwable ignored) {
            // Expected offline for legacy icons whose "meta" uses Guava ImmutableMap$SerializedForm
        }

        // 2. Fallback: exact binary scan for legacy Bukkit "type" string
        String latin = new String(decoded, StandardCharsets.ISO_8859_1);
        Matcher m = LEGACY_TYPE_PATTERN.matcher(latin);
        if (m.find()) {
            return new ParsedIcon(m.group(1).toUpperCase(Locale.ROOT), null);
        }
        return new ParsedIcon(null, null);
    }

    public static String extractMaterial(String base64) {
        return parse(base64).material();
    }

    private static byte[] findPaperBytes(Object obj) {
        if (obj instanceof Map<?, ?> map) {
            Object p = map.get("paper");
            if (p instanceof byte[] bytes) return bytes;
            for (Object v : map.values()) {
                byte[] found = findPaperBytes(v);
                if (found != null) return found;
            }
        } else if (obj instanceof Object[] arr) {
            for (Object el : arr) {
                byte[] found = findPaperBytes(el);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static String extractMaterialFromPaperBytes(byte[] paperBytes) {
        byte[] nbt = paperBytes;
        if (paperBytes.length >= 2 && (paperBytes[0] & 0xFF) == 0x1F && (paperBytes[1] & 0xFF) == 0x8B) {
            try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(paperBytes));
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = gis.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                }
                nbt = bos.toByteArray();
            } catch (Throwable ignored) {}
        }
        String latin = new String(nbt, StandardCharsets.ISO_8859_1);
        Matcher m = NBT_ID_PATTERN.matcher(latin);
        if (m.find()) {
            return m.group(1).toUpperCase(Locale.ROOT);
        }
        return null;
    }

    private static String findTypeInObject(Object obj) {
        if (obj instanceof Map<?, ?> map) {
            Object type = map.get("type");
            if (type instanceof String s && !s.isBlank()) return s;
            for (Object v : map.values()) {
                String found = findTypeInObject(v);
                if (found != null) return found;
            }
        } else if (obj instanceof Object[] arr) {
            for (Object el : arr) {
                String found = findTypeInObject(el);
                if (found != null) return found;
            }
        }
        return null;
    }
}
