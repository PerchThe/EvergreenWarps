package ever.green.warps.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.io.ByteArrayInputStream;
import java.io.ObjectInputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TextUtil {

    public static final String PRIMARY = "&#48ab76";
    public static final String ACCENT = "&#7db597";
    public static final String PREFIX = "&#48ab76WARP &8| &f";

    private static final Pattern HEX_AMP_PATTERN = Pattern.compile("&#([0-9a-fA-F]{6})");
    private static final Pattern BRACE_HEX_PATTERN = Pattern.compile("\\{#([0-9a-fA-F]{6})}");
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&')
            .hexColors()
            .build();
    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static volatile Plugin cachedChatPlugin;
    private static volatile Method cachedApplyEmojisAndSprites;

    private TextUtil() {}

    public static Component color(String raw) {
        if (raw == null || raw.isEmpty()) return Component.empty();
        String normalized = raw.indexOf('\u00A7') >= 0 ? raw.replace('\u00A7', '&') : raw;
        normalized = BRACE_HEX_PATTERN.matcher(normalized).replaceAll("&#$1");
        return LEGACY.deserialize(normalized).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /**
     * Parses hex/legacy colors AND applies EvergreenChat's server emojis + Minecraft 26.x sprites
     * (:bee:, :heart:, etc.) via reload-safe reflection. Falls back cleanly to color() if absent.
     */
    public static Component colorWithSprites(String raw) {
        Component base = color(raw);
        if (raw == null || raw.indexOf(':') < 0) return base;
        try {
            Plugin chat = Bukkit.getPluginManager().getPlugin("EvergreenChat");
            if (chat == null || !chat.isEnabled()) return base;
            Method m = cachedApplyEmojisAndSprites;
            if (cachedChatPlugin != chat || m == null) {
                Class<?> spriteCls = Class.forName("ever.green.util.SpriteUtil", true, chat.getClass().getClassLoader());
                m = spriteCls.getMethod("applyEmojisAndSprites", Component.class, int.class);
                cachedChatPlugin = chat;
                cachedApplyEmojisAndSprites = m;
            }
            Object res = m.invoke(null, base, 6);
            if (res instanceof Component comp) {
                return comp.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
            }
        } catch (Throwable ignored) {}
        return base;
    }

    public static List<Component> loreWithSprites(List<String> lines) {
        List<Component> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(colorWithSprites(line));
        }
        return out;
    }

    public static Component mini(String raw) {
        if (raw == null || raw.isEmpty()) return Component.empty();
        return MINI.deserialize(raw).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public static List<Component> lore(String... lines) {
        List<Component> out = new ArrayList<>(lines.length);
        for (String line : lines) {
            out.add(color(line));
        }
        return out;
    }

    public static List<Component> lore(List<String> lines) {
        List<Component> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(color(line));
        }
        return out;
    }

    public static String stripColors(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String cleaned = BRACE_HEX_PATTERN.matcher(raw).replaceAll("");
        cleaned = HEX_AMP_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = cleaned.replaceAll("(?i)[&\u00A7][0-9a-fk-or]", "");
        return cleaned;
    }

    public static int estimateTextWidth(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        String plain = PlainTextComponentSerializer.plainText().serialize(color(stripColors(raw)));
        int w = 0;
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            w += switch (c) {
                case 'i', '!', '.', ',', ':', ';', '|' -> 2;
                case '\'', 'l', '`', '•' -> 3;
                case 'I', 't', ' ', '[', ']' -> 4;
                case '"', '*', '(', ')', '{', '}', '<', '>', 'f', 'k' -> 5;
                default -> 6;
            };
        }
        return w;
    }

    /**
     * Pixel-centers a Minecraft chest GUI title (176px container, 8px left margin, 160px inner width)
     * using exact default-font glyph widths so every static and dynamic title sits centered.
     */
    public static Component centerGuiTitle(String raw) {
        if (raw == null || raw.isEmpty()) return Component.empty();
        String trimmed = raw.stripLeading();
        int visualWidth = Math.max(0, estimateTextWidth(trimmed) - 1);
        int delta = 160 - visualWidth;
        int spaces = delta <= 0 ? 0 : (delta % 8 == 4 ? delta / 8 : (int) Math.round(delta / 8.0));
        return color(" ".repeat(spaces) + trimmed);
    }

    public static ItemStack makeIcon(Material mat, String name, boolean glow, List<String> loreLines) {
        ItemStack stack = new ItemStack(mat != null && mat.isItem() ? mat : Material.COMPASS);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (name != null) meta.displayName(color(name));
            if (loreLines != null && !loreLines.isEmpty()) meta.lore(lore(loreLines));
            if (glow) meta.setEnchantmentGlintOverride(true);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public static ItemStack makeGlowingIcon(Material mat) {
        ItemStack stack = new ItemStack(mat != null && mat.isItem() ? mat : Material.COMPASS);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setEnchantmentGlintOverride(true);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public static String formatDuration(long seconds) {
        if (seconds <= 0) return "0s";
        long days = seconds / 86400;
        long hours = (seconds % 86400) / 3600;
        long mins = (seconds % 3600) / 60;
        long secs = seconds % 60;
        StringBuilder sb = new StringBuilder();
        if (days > 0) sb.append(days).append("d ");
        if (hours > 0) sb.append(hours).append("h ");
        if (mins > 0 && days == 0) sb.append(mins).append("m ");
        if (days == 0 && hours == 0 && secs > 0) sb.append(secs).append("s");
        String res = sb.toString().trim();
        return res.isEmpty() ? "0s" : res;
    }

    public static String prettyWorld(String world) {
        if (world == null) return "Unknown";
        return switch (world.toLowerCase(Locale.ROOT)) {
            case "nest", "world" -> "Overworld";
            case "nest_nether", "world_nether" -> "Nether";
            case "nest_the_end", "world_the_end" -> "The End";
            case "resource" -> "Resource Overworld";
            case "resourcenether" -> "Resource Nether";
            case "resourceend" -> "Resource End";
            default -> world;
        };
    }

    /**
     * Extracts the Minecraft Material name from a legacy PlayerWarps Base64 serialized ItemStack map.
     * Works both inside a live Paper server AND offline without Bukkit initialized!
     */
    @SuppressWarnings("unchecked")
    public static String extractMaterialFromLegacyBase64(String base64) {
        if (base64 == null || base64.isBlank()) return null;
        try {
            byte[] decoded = Base64.getDecoder().decode(base64.trim());
            // 1. Fast Java ObjectInputStream decode (maps of String -> Object)
            try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(decoded))) {
                Object obj = ois.readObject();
                String mat = findTypeInObject(obj);
                if (mat != null) return mat.toUpperCase(Locale.ROOT);
            } catch (Throwable ignored) {
                // Fallback: scan raw serialized UTF bytes for "type" -> material token
                String ascii = new String(decoded, StandardCharsets.ISO_8859_1);
                Matcher m = Pattern.compile("type.{1,6}([A-Z][A-Z0-9_]{2,40})").matcher(ascii);
                if (m.find()) {
                    return m.group(1).toUpperCase(Locale.ROOT);
                }
            }
        } catch (Throwable ignored) {}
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
        } else if (obj instanceof Iterable<?> it) {
            for (Object el : it) {
                String found = findTypeInObject(el);
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * Best-effort runtime deserialization of an ItemStack from legacy PlayerWarps Base64.
     * Falls back cleanly to iconMaterial if the legacy serialized item cannot be restored.
     */
    @SuppressWarnings("unchecked")
    public static ItemStack deserializeLegacyIcon(String base64, String fallbackMaterial) {
        if (base64 != null && !base64.isBlank()) {
            try {
                byte[] decoded = Base64.getDecoder().decode(base64.trim());
                try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(decoded))) {
                    Object obj = ois.readObject();
                    Map<String, Object> map = null;
                    if (obj instanceof Map<?, ?> m) {
                        map = (Map<String, Object>) m;
                    } else if (obj instanceof Object[] arr && arr.length > 0 && arr[0] instanceof Map<?, ?> m) {
                        map = (Map<String, Object>) m;
                    }
                    if (map != null && map.containsKey("type")) {
                        ItemStack deserialized = ItemStack.deserialize(map);
                        if (deserialized != null && !deserialized.getType().isAir()) {
                            return deserialized;
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (fallbackMaterial != null && !fallbackMaterial.isBlank()) {
            Material mat = Material.matchMaterial(fallbackMaterial);
            if (mat != null && mat.isItem() && !mat.isAir()) {
                return new ItemStack(mat);
            }
        }
        return null;
    }

    public static List<String> wrapLines(String text, int maxChars, String prefix) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isBlank()) return out;
        String[] words = text.trim().split("\\s+");
        StringBuilder cur = new StringBuilder();
        String activeColor = prefix != null ? prefix : "";
        for (String w : words) {
            if (!cur.isEmpty() && stripColors(cur + " " + w).length() > maxChars) {
                String line = activeColor + cur;
                out.add(line);
                activeColor = extractLastColors(line, prefix != null ? prefix : "");
                cur = new StringBuilder(w);
            } else {
                if (!cur.isEmpty()) cur.append(' ');
                cur.append(w);
            }
        }
        if (!cur.isEmpty()) out.add(activeColor + cur);
        return out;
    }

    private static String extractLastColors(String line, String fallback) {
        String normalized = line.replace('\u00A7', '&');
        normalized = BRACE_HEX_PATTERN.matcher(normalized).replaceAll("&#$1");
        String lastColor = fallback;
        StringBuilder formats = new StringBuilder();
        for (int i = 0; i < normalized.length() - 1; i++) {
            if (normalized.charAt(i) != '&') continue;
            char next = normalized.charAt(i + 1);
            if (next == '#' && i + 7 < normalized.length()) {
                String hex = normalized.substring(i, i + 8);
                if (HEX_AMP_PATTERN.matcher(hex).matches()) {
                    lastColor = hex;
                    formats.setLength(0);
                    i += 7;
                }
            } else {
                char lower = Character.toLowerCase(next);
                if ((lower >= '0' && lower <= '9') || (lower >= 'a' && lower <= 'f')) {
                    lastColor = "&" + lower;
                    formats.setLength(0);
                    i++;
                } else if (lower == 'r') {
                    lastColor = fallback;
                    formats.setLength(0);
                    i++;
                } else if (lower >= 'k' && lower <= 'o') {
                    formats.append('&').append(lower);
                    i++;
                }
            }
        }
        return lastColor + formats;
    }
}
