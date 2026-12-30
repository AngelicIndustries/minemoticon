package industries.angelic.minemoticon;

import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.function.BiConsumer;

import net.minecraft.client.Minecraft;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import industries.angelic.minemoticon.api.Emoji;
import industries.angelic.minemoticon.api.EmojiFromAtlas;
import industries.angelic.minemoticon.api.EmojiFromFont;
import industries.angelic.minemoticon.api.EmojiFromPack;
import industries.angelic.minemoticon.api.EmojiFromResource;
import industries.angelic.minemoticon.api.EmojiFromTwitmoji;
import industries.angelic.minemoticon.api.MinemoticonApi;
import industries.angelic.minemoticon.colorfont.AtlasBuilder;
import industries.angelic.minemoticon.colorfont.ColorFont;
import industries.angelic.minemoticon.colorfont.EmojiAtlas;
import industries.angelic.minemoticon.font.CustomFontSource;
import industries.angelic.minemoticon.font.FontSource;
import industries.angelic.minemoticon.font.FontStack;
import industries.angelic.minemoticon.font.FontVariationConfig;
import industries.angelic.minemoticon.font.MinecraftFontSource;
import industries.angelic.minemoticon.font.TwemojiFontSource;
import industries.angelic.minemoticon.network.EmoteClientHandler;
import industries.angelic.minemoticon.render.EmojiRenderer;

public class ClientEmojiHandler {

    public static final Map<String, List<Emoji>> EMOJI_MAP = new LinkedHashMap<>();
    public static final List<Emoji> EMOJI_LIST = new ArrayList<>();
    public static final List<Emoji> EMOJI_WITH_TEXTS = new ArrayList<>();
    public static final Map<String, Emoji> EMOJI_LOOKUP = new HashMap<>();
    // All emojis by short name (for suggestion helper collision display)
    public static final Map<String, List<Emoji>> EMOJI_BY_SHORT_NAME = new HashMap<>();
    // Keyed by first char of the unicode string, values sorted longest-first
    public static final Map<Character, List<String>> UNICODE_KEYS_BY_CHAR = new HashMap<>();
    public static final Map<String, Emoji> EMOJI_UNICODE_LOOKUP = new HashMap<>();
    public static final Map<String, Emoji> EMOJI_PUA_LOOKUP = new HashMap<>();
    public static final List<String> CATEGORIES = new ArrayList<>();
    // Flat list: String (category name) or Emoji[] (row of up to 9)
    public static final List<Object> PICKER_LINES = new ArrayList<>();
    // Maps category name to its line index in PICKER_LINES
    public static final Map<String, Integer> CATEGORY_LINE_INDEX = new LinkedHashMap<>();

    // Standard category order matching most chat platforms
    private static final String[] CATEGORY_ORDER = { "Smileys & Emotion", "People & Body", "Animals & Nature",
        "Food & Drink", "Travel & Places", "Activities", "Objects", "Symbols", "Flags" };
    // Pack emojis tracked separately for reload cleanup
    private static final List<EmojiFromPack> PACK_EMOJIS = new ArrayList<>();
    private static final List<EmojiFromResource> RESOURCE_EMOJIS = new ArrayList<>();
    // Maps pack category name -> icon emoji (for category pill in picker)
    public static final Map<String, Emoji> PACK_CATEGORY_ICONS = new HashMap<>();
    public static boolean error = false;
    private static volatile boolean ready = false;
    private static FontStack fontStack;
    private static final ThreadLocal<FontStack> FONT_STACK_OVERRIDE = new ThreadLocal<>();
    // All loaded font sources (enabled + available), for the GUI
    private static List<FontSource> allSources = new ArrayList<>();
    private static EmojiAtlas emojiAtlas;

    public static boolean isReady() {
        return ready;
    }

    public static FontStack getFontStack() {
        FontStack override = FONT_STACK_OVERRIDE.get();
        return override != null ? override : fontStack;
    }

    public static FontStack pushFontStackOverride(FontStack override) {
        FontStack previous = FONT_STACK_OVERRIDE.get();
        if (override == null) {
            FONT_STACK_OVERRIDE.remove();
        } else {
            FONT_STACK_OVERRIDE.set(override);
        }
        return previous;
    }

    public static void popFontStackOverride(FontStack previous) {
        if (previous == null) {
            FONT_STACK_OVERRIDE.remove();
        } else {
            FONT_STACK_OVERRIDE.set(previous);
        }
    }

    public static List<FontSource> getAllSources() {
        return allSources;
    }

    public static void setup() {
        // Load font stack for rendering
        loadFontStack();

        // Clean stale atlas caches from previous font versions
        String fontHash = fontStack != null ? fontStack.getEmojiFontHash() : null;
        if (fontHash != null) {
            AtlasBuilder.cleanStaleCaches(fontHash);
        }

        // Load packs synchronously (local files, fast)
        loadPacks();
        reloadResourceEmojis(false);

        // Load twemoji from bundled/cached data synchronously (instant, no network)
        String localData = EmojiConfig.enableTwemoji ? loadLocalEmojiJson() : null;
        if (localData != null) {
            parseTwemojis(localData);
        }

        buildPickerData();
        ready = true;
        Minemoticon.LOG.info("Loaded {} emojis ({} from packs)", EMOJI_LIST.size(), PACK_EMOJIS.size());

        // Check for emoji data updates in the background
        if (EmojiConfig.enableTwemoji && EmojiConfig.checkForEmojiUpdates) {
            new Thread(() -> {
                String updated = downloadEmojiJsonUpdate();
                // A server can return the same data with HTTP 200. Keep the atlas already loading.
                if (updated != null && !updated.equals(localData)) {
                    Minecraft.getMinecraft()
                        .func_152344_a(() -> {
                            clearTwemojiData();
                            parseTwemojis(updated);
                            buildPickerData();
                            Minemoticon.LOG.info("Updated emoji data, now {} emojis", EMOJI_LIST.size());
                        });
                }
            }, "Minemoticon Emoji Updater").start();
        }
    }

    public static void reloadFontStack() {
        // Clear all stock emojis and reload with new font stack
        clearTwemojiData();
        emojiAtlas = null;
        industries.angelic.minemoticon.api.EmojiFromAtlas.resetAtlasRegistration();
        industries.angelic.minemoticon.font.GlyphCache.invalidateAll();

        loadFontStack();

        if (EmojiConfig.enableTwemoji) {
            String localData = loadLocalEmojiJson();
            if (localData != null) {
                parseTwemojis(localData);
            }
        }

        buildPickerData();
        Minemoticon.LOG.info("Reloaded font stack, {} emojis", EMOJI_LIST.size());
    }

    public static void reloadPacks() {
        // Destroy old pack textures
        for (var pack : PACK_EMOJIS) {
            pack.destroy();
            for (String key : pack.strings) {
                EMOJI_LOOKUP.remove(key);
            }
            EMOJI_LIST.remove(pack);
        }
        EMOJI_BY_SHORT_NAME.values()
            .forEach(list -> list.removeIf(e -> e instanceof EmojiFromPack));
        EMOJI_BY_SHORT_NAME.values()
            .removeIf(List::isEmpty);
        EMOJI_MAP.values()
            .forEach(list -> list.removeIf(e -> e instanceof EmojiFromPack));
        EMOJI_MAP.values()
            .removeIf(List::isEmpty);
        PACK_CATEGORY_ICONS.values()
            .removeIf(e -> e instanceof EmojiFromPack);
        PACK_EMOJIS.clear();
        EmoteClientHandler.onPacksReloaded();
        restoreHiddenAliases();

        loadPacks();
        reloadResourceEmojis(false);
        buildPickerData();
        Minemoticon.LOG.info("Reloaded packs: {} pack emojis", PACK_EMOJIS.size());
    }

    // An emoji that replaced another under the same :name: was removed, the other one gets it back
    public static void restoreHiddenAliases() {
        for (int i = PACK_EMOJIS.size() - 1; i >= 0; i--) {
            EmojiFromPack pack = PACK_EMOJIS.get(i);
            for (String key : pack.strings) {
                EMOJI_LOOKUP.putIfAbsent(key, pack);
            }
        }
        for (EmojiFromResource resource : RESOURCE_EMOJIS) {
            EMOJI_LOOKUP.putIfAbsent(resource.getNamespaced(), resource);
        }
        for (var entry : EMOJI_BY_SHORT_NAME.entrySet()) {
            if (!entry.getValue()
                .isEmpty()) {
                EMOJI_LOOKUP.putIfAbsent(
                    entry.getKey(),
                    entry.getValue()
                        .get(0));
            }
        }
    }

    public static void reloadResourceEmojis() {
        reloadResourceEmojis(true);
    }

    private static void reloadResourceEmojis(boolean rebuildPicker) {
        clearResourceEmojis();
        for (var registration : MinemoticonApi.getRegisteredResourceEmojis()) {
            EmojiFromResource emoji = new EmojiFromResource(
                registration.prefix,
                registration.name,
                registration.category,
                registration.resourceLocation);
            EMOJI_LOOKUP.put(emoji.getNamespaced(), emoji);
            if (!registration.hideFromPicker) {
                registerShortName(emoji.getNamespaced(), emoji);
                EMOJI_MAP.computeIfAbsent(registration.category, ignored -> new ArrayList<>())
                    .add(emoji);
                EMOJI_LIST.add(emoji);
                PACK_CATEGORY_ICONS.putIfAbsent(registration.category, emoji);
            }
            RESOURCE_EMOJIS.add(emoji);
        }
        if (rebuildPicker) {
            buildPickerData();
        }
    }

    private static void loadPacks() {
        var packs = EmojiPackLoader.loadPacks();
        for (var pack : packs) {
            EmojiFromPack iconEmoji = null;

            for (var entry : pack.entries) {
                var emoji = new EmojiFromPack(entry.name, pack.displayName, pack.folderName, entry.imageFile);
                // Namespaced key always registered (for wire format)
                EMOJI_LOOKUP.put(emoji.getNamespaced(), emoji);
                // Short key: pack overrides stock for rendering
                EMOJI_LOOKUP.put(":" + entry.name + ":", emoji);
                registerShortName(":" + entry.name + ":", emoji);
                EMOJI_MAP.computeIfAbsent(pack.displayName, k -> new ArrayList<>())
                    .add(emoji);
                EMOJI_LIST.add(emoji);
                PACK_EMOJIS.add(emoji);

                if (entry.name.equals(pack.iconEmojiName)) {
                    iconEmoji = emoji;
                }
                if (iconEmoji == null) {
                    iconEmoji = emoji; // first emoji as fallback
                }
            }

            if (iconEmoji != null) {
                PACK_CATEGORY_ICONS.put(pack.displayName, iconEmoji);
            }
        }
    }

    private static void clearResourceEmojis() {
        for (var emoji : RESOURCE_EMOJIS) {
            emoji.destroy();
            for (String key : emoji.strings) {
                EMOJI_LOOKUP.remove(key);
            }
            EMOJI_LIST.remove(emoji);
        }
        EMOJI_BY_SHORT_NAME.values()
            .forEach(list -> list.removeIf(e -> e instanceof EmojiFromResource));
        EMOJI_BY_SHORT_NAME.values()
            .removeIf(List::isEmpty);
        EMOJI_MAP.values()
            .forEach(list -> list.removeIf(e -> e instanceof EmojiFromResource));
        EMOJI_MAP.values()
            .removeIf(List::isEmpty);
        PACK_CATEGORY_ICONS.entrySet()
            .removeIf(entry -> entry.getValue() instanceof EmojiFromResource);
        RESOURCE_EMOJIS.clear();
    }

    public static File getFontsDir() {
        return new File(Minemoticon.configDir(), "fonts");
    }

    private static void loadFontStack() {
        getFontsDir().mkdirs();

        // Build all available font sources
        var sources = new ArrayList<FontSource>();
        var sourceById = new HashMap<String, FontSource>();

        // Built-in: Minecraft
        var mcSource = new MinecraftFontSource();
        sources.add(mcSource);
        sourceById.put(mcSource.getId(), mcSource);

        Map<String, Map<String, Float>> variationSettings = FontVariationConfig
            .parse(EmojiConfig.fontVariationSettings);

        // Built-in: Twemoji
        var twemojiSource = TwemojiFontSource.load(variationSettings.get(TwemojiFontSource.ID));
        if (twemojiSource != null) {
            sources.add(twemojiSource);
            sourceById.put(twemojiSource.getId(), twemojiSource);
        }

        // Custom fonts from fonts directory
        File[] fontFiles = getFontsDir().listFiles(f -> f.isFile() && isSupportedFontFile(f.getName()));
        if (fontFiles != null) {
            java.util.Arrays.sort(
                fontFiles,
                Comparator.comparing(
                    f -> f.getName()
                        .toLowerCase()));
            for (File file : fontFiles) {
                var custom = CustomFontSource.load(file, variationSettings.get(file.getName()));
                if (custom != null) {
                    sources.add(custom);
                    sourceById.put(custom.getId(), custom);
                }
            }
        }

        allSources = sources;

        // Build enabled list from config order
        var enabled = new ArrayList<FontSource>();
        if (EmojiConfig.fontStack != null) {
            for (String id : EmojiConfig.fontStack) {
                FontSource source = sourceById.get(id);
                if (source != null) {
                    enabled.add(source);
                }
            }
        }

        // Fallback: if nothing is enabled, use defaults
        if (enabled.isEmpty()) {
            if (twemojiSource != null) enabled.add(twemojiSource);
            enabled.add(mcSource);
        }

        fontStack = new FontStack(enabled);
        Minemoticon.LOG.info(
            "Loaded font stack: {} sources enabled, emoji font hash: {}",
            enabled.size(),
            fontStack.getEmojiFontHash());
    }

    private static boolean isSupportedFontFile(String name) {
        String lower = name.toLowerCase();
        return lower.endsWith(".ttf") || lower.endsWith(".otf");
    }

    private static final String EMOJI_JSON_URL = "https://raw.githubusercontent.com/iamcal/emoji-data/master/emoji.json";

    private static File getEmojiCacheFile() {
        return new File(Minemoticon.configDir(), "emoji_data.json");
    }

    private static final String BUNDLED_RESOURCE = "/assets/minemoticon/emoji_data.json";

    // Load emoji JSON from cache or bundled resource (no network)
    private static String loadLocalEmojiJson() {
        // Try disk cache first
        if (getEmojiCacheFile().isFile()) {
            try {
                var data = new String(Files.readAllBytes(getEmojiCacheFile().toPath()), StandardCharsets.UTF_8);
                Minemoticon.debug("Loaded emoji data from cache ({} bytes)", data.length());
                return data;
            } catch (IOException e) {
                Minemoticon.LOG.warn("Failed to read emoji cache", e);
            }
        }

        // Fall back to bundled resource in jar
        try (var stream = ClientEmojiHandler.class.getResourceAsStream(BUNDLED_RESOURCE)) {
            if (stream != null) {
                var scanner = new Scanner(stream, StandardCharsets.UTF_8.toString());
                scanner.useDelimiter("\\A");
                var data = scanner.hasNext() ? scanner.next() : "";
                Minemoticon.debug("Loaded emoji data from bundled resource ({} bytes)", data.length());
                return data;
            }
        } catch (IOException e) {
            Minemoticon.LOG.warn("Failed to read bundled emoji data", e);
        }

        return null;
    }

    // Check for updated emoji data, returns new JSON or null if no update
    private static String downloadEmojiJsonUpdate() {
        try {
            var conn = (HttpURLConnection) new URL(EMOJI_JSON_URL).openConnection();
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Minemoticon)");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(10000);

            if (getEmojiCacheFile().isFile()) {
                conn.setIfModifiedSince(getEmojiCacheFile().lastModified());
            }

            conn.connect();
            int code = conn.getResponseCode();

            if (code == 304) {
                Minemoticon.debug("Emoji data not modified, using current data");
                return null;
            }

            if (code / 100 == 2) {
                try (var scanner = new Scanner(conn.getInputStream(), StandardCharsets.UTF_8.toString())) {
                    scanner.useDelimiter("\\A");
                    String fresh = scanner.hasNext() ? scanner.next() : "";
                    if (!fresh.isEmpty()) {
                        getEmojiCacheFile().getParentFile()
                            .mkdirs();
                        Files.write(getEmojiCacheFile().toPath(), fresh.getBytes(StandardCharsets.UTF_8));
                        Minemoticon.debug("Downloaded updated emoji data ({} bytes)", fresh.length());
                        return fresh;
                    }
                }
            }

            Minemoticon.LOG.warn("Emoji data download returned HTTP {}", code);
        } catch (IOException e) {
            Minemoticon.debug("Failed to check for emoji updates: {}", e.getMessage());
        }
        return null;
    }

    private static void parseTwemojis(String jsonText) {
        try {
            var root = new JsonParser().parse(jsonText);

            // First pass: collect glyph entries for atlas building
            var glyphEntries = new ArrayList<AtlasBuilder.GlyphEntry>();
            boolean useAtlas = shouldUseAtlas();

            // Build atlas before creating emoji objects
            if (useAtlas) {
                // Collect all glyphs that either font can render
                for (JsonElement element : root.getAsJsonArray()) {
                    var obj = element.getAsJsonObject();
                    if (!obj.get("has_img_twitter")
                        .getAsBoolean()) continue;
                    if ("Component".equals(
                        obj.get("category")
                            .getAsString()))
                        continue;
                    addAtlasGlyph(
                        obj.get("unified")
                            .getAsString(),
                        glyphEntries);
                    forEachSkinVariation(
                        obj,
                        (tones, variation) -> addAtlasGlyph(
                            variation.get("unified")
                                .getAsString(),
                            glyphEntries));
                }
                // Pass both fonts to atlas builder -- it tries primary first, falls back to bundled
                emojiAtlas = AtlasBuilder.loadOrBuild(
                    fontStack.getEmojiFont(),
                    fontStack.getEmojiFallbackFont(),
                    fontStack.getEmojiFontHash(),
                    fontStack.getEmojiFallbackFontHash(),
                    glyphEntries);
            }

            // Second pass: create emoji objects
            for (JsonElement element : root.getAsJsonArray()) {
                var obj = element.getAsJsonObject();
                if (!obj.get("has_img_twitter")
                    .getAsBoolean()) continue;
                if ("Component".equals(
                    obj.get("category")
                        .getAsString()))
                    continue;

                String emojiName = obj.get("short_name")
                    .getAsString();
                String location = obj.get("image")
                    .getAsString();
                int sort = obj.get("sort_order")
                    .getAsInt();
                String category = obj.get("category")
                    .getAsString();
                String unified = obj.get("unified")
                    .getAsString();

                int[] codepoints = java.util.Arrays.stream(unified.split("-"))
                    .mapToInt(hex -> Integer.parseInt(hex, 16))
                    .toArray();

                Emoji emoji = createStockEmoji(unified, emojiName, location, sort, category, codepoints, useAtlas);

                obj.get("short_names")
                    .getAsJsonArray()
                    .forEach(e -> emoji.strings.add(":" + e.getAsString() + ":"));

                if (emoji.strings.contains(":face_with_symbols_on_mouth:")) {
                    emoji.strings.add(":swear:");
                }

                if (!obj.get("texts")
                    .isJsonNull()) {
                    obj.get("texts")
                        .getAsJsonArray()
                        .forEach(e -> emoji.texts.add(e.getAsString()));
                }

                for (String key : emoji.strings) {
                    EMOJI_LOOKUP.putIfAbsent(key, emoji);
                    registerShortName(key, emoji);
                }

                registerUnicode(unified, emoji);

                // Skin tone variants render and match in text, but stay out of the picker and shortcodes
                forEachSkinVariation(obj, (tones, variation) -> {
                    String variantUnified = variation.get("unified")
                        .getAsString();
                    Emoji variant = createStockEmoji(
                        variantUnified,
                        emojiName,
                        variation.get("image")
                            .getAsString(),
                        sort,
                        category,
                        toCodepoints(variantUnified),
                        useAtlas);
                    variant.strings.add(":" + emojiName + ":" + skinToneShortcodes(tones));
                    registerUnicode(variantUnified, variant);
                });

                EMOJI_MAP.computeIfAbsent(emoji.category, k -> new ArrayList<>())
                    .add(emoji);
                EMOJI_LIST.add(emoji);

                if (!emoji.texts.isEmpty()) {
                    EMOJI_WITH_TEXTS.add(emoji);
                }
            }

            EMOJI_WITH_TEXTS.sort(Comparator.comparingInt(e -> e.sort));
            EMOJI_MAP.values()
                .forEach(list -> list.sort(Comparator.comparingInt(e -> e.sort)));
            UNICODE_KEYS_BY_CHAR.values()
                .forEach(list -> list.sort((a, b) -> b.length() - a.length()));
        } catch (Exception e) {
            error = true;
            Minemoticon.LOG.error("Failed to parse twemoji data", e);
        }
    }

    private static Emoji createStockEmoji(String unified, String name, String location, int sort, String category,
        int[] codepoints, boolean useAtlas) {
        String unicodeStr = unifiedToString(unified);
        ColorFont renderFont = codepoints.length > 0 ? pickFontForGlyph(codepoints) : null;
        ColorFont primaryFont = codepoints.length > 0 ? pickPrimaryFontForGlyph(codepoints) : null;
        ColorFont fallbackFont = codepoints.length > 0 ? pickFallbackFontForGlyph(codepoints, primaryFont) : null;

        Emoji emoji;
        if (useAtlas && renderFont != null) {
            emoji = new EmojiFromAtlas(emojiAtlas, unified);
        } else if (primaryFont != null || fallbackFont != null) {
            var cdnFallback = new EmojiFromTwitmoji();
            cdnFallback.name = name;
            cdnFallback.location = location;
            cdnFallback.sort = sort;
            cdnFallback.category = category;
            cdnFallback.unicodeString = unicodeStr;
            emoji = new EmojiFromFont(primaryFont, fallbackFont, cdnFallback, codepoints);
        } else {
            emoji = new EmojiFromTwitmoji();
        }
        emoji.name = name;
        emoji.location = location;
        emoji.sort = sort;
        emoji.category = category;
        emoji.unicodeString = unicodeStr;
        return emoji;
    }

    private static void addAtlasGlyph(String unified, List<AtlasBuilder.GlyphEntry> glyphEntries) {
        int[] codepoints = toCodepoints(unified);
        if (codepoints.length > 0 && pickFontForGlyph(codepoints) != null) {
            glyphEntries.add(new AtlasBuilder.GlyphEntry(unified, codepoints));
        }
    }

    // emoji-data lists skin tone variants (thumbs up + medium skin tone, ...) under their base emoji,
    // keyed by the tone modifiers they use ("1F3FD", or "1F3FB-1F3FC" for two people)
    private static void forEachSkinVariation(JsonObject obj, BiConsumer<String, JsonObject> action) {
        JsonElement variations = obj.get("skin_variations");
        if (variations == null || !variations.isJsonObject()) return;
        for (Map.Entry<String, JsonElement> entry : variations.getAsJsonObject()
            .entrySet()) {
            JsonObject variation = entry.getValue()
                .getAsJsonObject();
            if (variation.get("has_img_twitter")
                .getAsBoolean()) {
                action.accept(entry.getKey(), variation);
            }
        }
    }

    // Slack style names: 1F3FB..1F3FF are :skin-tone-2: .. :skin-tone-6:
    private static String skinToneShortcodes(String tones) {
        var sb = new StringBuilder();
        for (String tone : tones.split("-")) {
            sb.append(":skin-tone-")
                .append(Integer.parseInt(tone, 16) - 0x1F3FB + 2)
                .append(':');
        }
        return sb.toString();
    }

    private static int[] toCodepoints(String unified) {
        return java.util.Arrays.stream(unified.split("-"))
            .mapToInt(hex -> Integer.parseInt(hex, 16))
            .toArray();
    }

    private static boolean shouldUseAtlas() {
        if (fontStack == null || fontStack.getEmojiFontHash() == null) return false;
        return fontStack.isPrimaryEmojiTwemoji();
    }

    private static ColorFont pickFontForGlyph(int[] codepoints) {
        if (fontStack == null) return null;
        ColorFont primary = fontStack.getEmojiFont();
        ColorFont fallback = fontStack.getEmojiFallbackFont();
        if (primary != null && primary.canRender(codepoints)) return primary;
        if (fallback != null && fallback.canRender(codepoints)) return fallback;
        return null;
    }

    private static ColorFont pickPrimaryFontForGlyph(int[] codepoints) {
        if (fontStack == null) return null;
        ColorFont primary = fontStack.getEmojiFont();
        if (primary != null && primary.canRender(codepoints)) return primary;
        ColorFont fallback = fontStack.getEmojiFallbackFont();
        if (fallback != null && fallback.canRender(codepoints)) return fallback;
        return null;
    }

    private static ColorFont pickFallbackFontForGlyph(int[] codepoints, ColorFont primaryFont) {
        if (fontStack == null) return null;
        ColorFont fallback = fontStack.getEmojiFallbackFont();
        if (fallback != null && fallback != primaryFont && fallback.canRender(codepoints)) return fallback;
        return null;
    }

    private static boolean isStockEmoji(Emoji e) {
        return e instanceof EmojiFromTwitmoji || e instanceof EmojiFromFont || e instanceof EmojiFromAtlas;
    }

    private static void clearTwemojiData() {
        EMOJI_LIST.removeIf(ClientEmojiHandler::isStockEmoji);
        EMOJI_WITH_TEXTS.removeIf(ClientEmojiHandler::isStockEmoji);
        EMOJI_LOOKUP.values()
            .removeIf(ClientEmojiHandler::isStockEmoji);
        EMOJI_UNICODE_LOOKUP.values()
            .removeIf(ClientEmojiHandler::isStockEmoji);
        EMOJI_BY_SHORT_NAME.values()
            .forEach(list -> list.removeIf(ClientEmojiHandler::isStockEmoji));
        EMOJI_BY_SHORT_NAME.values()
            .removeIf(List::isEmpty);
        UNICODE_KEYS_BY_CHAR.clear();
        for (String cat : CATEGORY_ORDER) {
            EMOJI_MAP.remove(cat);
        }
    }

    public static void buildPickerData() {
        EmojiRenderer.invalidateParseCache();
        CATEGORIES.clear();
        PICKER_LINES.clear();
        CATEGORY_LINE_INDEX.clear();

        // Server pack categories first (contain EmojiFromRemote with usable=true)
        for (var entry : EMOJI_MAP.entrySet()) {
            if (!isStandardCategory(entry.getKey()) && hasRemoteUsable(entry.getValue())) {
                addCategory(entry.getKey(), entry.getValue());
            }
        }
        // Then client pack categories (non-standard, no remote usable)
        for (var entry : EMOJI_MAP.entrySet()) {
            if (!isStandardCategory(entry.getKey()) && !CATEGORIES.contains(entry.getKey())) {
                addCategory(entry.getKey(), entry.getValue());
            }
        }
        // Then standard categories in platform-standard order
        for (String cat : CATEGORY_ORDER) {
            if (EMOJI_MAP.containsKey(cat)) {
                addCategory(cat, EMOJI_MAP.get(cat));
            }
        }
    }

    public static void registerShortName(String shortKey, Emoji emoji) {
        EMOJI_BY_SHORT_NAME.computeIfAbsent(shortKey, k -> new ArrayList<>())
            .add(emoji);
    }

    private static boolean hasRemoteUsable(List<Emoji> emojis) {
        for (var e : emojis) {
            if (e instanceof industries.angelic.minemoticon.api.EmojiFromRemote r && r.isUsable()) return true;
        }
        return false;
    }

    private static boolean isStandardCategory(String name) {
        for (String cat : CATEGORY_ORDER) {
            if (cat.equals(name)) return true;
        }
        return false;
    }

    private static void addCategory(String name, List<Emoji> emojis) {
        CATEGORIES.add(name);
        CATEGORY_LINE_INDEX.put(name, PICKER_LINES.size());
        PICKER_LINES.add(name);
        for (int i = 0; i < emojis.size(); i += 9) {
            var row = new Emoji[9];
            for (int j = 0; j < 9 && i + j < emojis.size(); j++) {
                row[j] = emojis.get(i + j);
            }
            PICKER_LINES.add(row);
        }
    }

    private static void registerUnicode(String unified, Emoji emoji) {
        String str = unifiedToString(unified);
        EMOJI_UNICODE_LOOKUP.put(str, emoji);
        UNICODE_KEYS_BY_CHAR.computeIfAbsent(str.charAt(0), k -> new ArrayList<>())
            .add(str);

        // Also register without variation selectors so both ☃ and ☃️ work
        String stripped = unified.replaceAll("-FE0F", "");
        if (!stripped.equals(unified)) {
            String strStripped = unifiedToString(stripped);
            EMOJI_UNICODE_LOOKUP.putIfAbsent(strStripped, emoji);
            UNICODE_KEYS_BY_CHAR.computeIfAbsent(strStripped.charAt(0), k -> new ArrayList<>())
                .add(strStripped);
        }
    }

    private static String unifiedToString(String unified) {
        var sb = new StringBuilder();
        for (String hex : unified.split("-")) {
            sb.appendCodePoint(Integer.parseInt(hex, 16));
        }
        return sb.toString();
    }

}
