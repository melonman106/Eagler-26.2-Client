package com.melonman106.vbvclient;

import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.item.MissingItemModel;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * OptiFine Custom Item Textures (CIT) for resource packs.
 *
 * <p>Packs put {@code assets/<namespace>/optifine/cit/<folder>/<name>.properties} (or the older
 * {@code mcpatcher/cit}) next to the replacement PNGs. This class reads the common item rules and
 * applies a matched rule to the item's baked render state:</p>
 *
 * <ul>
 *   <li>{@code items=} with exact ids, namespaces and a trailing {@code *};</li>
 *   <li>{@code texture=} replaces the sprite of every quad in the item model;</li>
 *   <li>{@code model=} replaces the item model id for this stack before it is baked;</li>
 *   <li>{@code damage=}, {@code damageMask=}, {@code stackSize=} (numbers, ranges and percentages);</li>
 *   <li>{@code enchantments=} (any level, an exact level or a range, with {@code !} negation);</li>
 *   <li>{@code hand=main|off} and {@code weather=clear|rain|thunder};</li>
 *   <li>{@code biomes=}, {@code heights=}, {@code mobs=} and {@code professions=} where the item has
 *       an owner to sample them from;</li>
 *   <li>common {@code nbt.*} conditions: {@code display.Name}, {@code display.Lore},
 *       {@code CustomModelData}, {@code Damage} and {@code Unbreakable}.</li>
 * </ul>
 *
 * <p>Rules are scanned during resource reload ({@link #reload}) and capped at
 * {@link #MAX_RULES}. A rule with a condition this port cannot evaluate is not applied, so a
 * half-understood rule cannot silently replace the wrong item. Not read: armour and potion CIT
 * types, {@code texture.<layer>}, {@code enchantmentIds}, {@code ipattern}/{@code pattern} regex
 * NBT, {@code display.color}, {@code HideFlags}, {@code damageMask} values above 32 bits and
 * per-slot {@code slots}. Those are counted and reported once in the console.</p>
 *
 * <p>The render hook is installed by {@code patch_cit.py}: the item model id may be replaced in
 * {@code ItemModelResolver.appendItemLayers} before the model runs, and the produced quads are
 * remapped in {@code ItemStackRenderState.vbvCitRemap}. The parser itself only uses
 * {@link Properties} and primitives, so it is easy to test on a plain JVM.</p>
 */
public final class VBVCit {
    private static final String LOG = "[VBV CIT] ";
    private static final int MAX_RULES = 256;
    private static final int MAX_PROPERTIES_BYTES = 1_000_000;
    private static final int MAX_TOTAL_PROPERTIES_BYTES = 4_000_000;
    private static final int MAX_REPORTED_NOTES = 12;
    private static final Object LOCK = new Object();

    private static volatile boolean enabled = true;
    private static volatile List<Rule> rules = List.of();
    private static volatile ResourceManager scannedManager;
    private static volatile int skippedRules;
    private static final Set<String> NOTES = Collections.synchronizedSet(new LinkedHashSet<>());

    private VBVCit() {}

    // ------------------------------------------------------------------------------------------------
    // Switch and report.

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static void toggle() {
        enabled = !enabled;
    }

    public static int ruleCount() {
        return rules.size();
    }

    public static int skippedRules() {
        return skippedRules;
    }

    public static List<String> notes() {
        synchronized (NOTES) {
            return List.copyOf(NOTES);
        }
    }

    private static void note(String message) {
        if (message == null) return;
        synchronized (NOTES) {
            if (NOTES.size() < MAX_REPORTED_NOTES) NOTES.add(message);
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Render hooks.

    /**
     * Replaces the item model id when a CIT rule names a {@code model}. Called by the patched
     * {@code ItemModelResolver.appendItemLayers} before the model is updated.
     */
    public static Identifier modelOverride(ItemStack stack, Identifier current,
                                           ItemDisplayContext context, Level level, ItemOwner owner) {
        if (!enabled || stack == null || stack.isEmpty()) return current;
        Rule rule;
        try {
            ensureScanned();
            rule = best(stack, context, level, owner);
        } catch (Throwable t) {
            // A malformed pack condition must not break item rendering (or the whole frame).
            return current;
        }
        if (rule == null || rule.model == null) return current;
        Identifier model = resolve(rule.model, rule.namespace, true);
        if (model == null) return current;
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft != null
                && minecraft.getModelManager().getItemModel(model) instanceof MissingItemModel) {
                note("model '" + rule.model + "' from " + rule.source + " does not exist");
                return current;
            }
        } catch (Throwable ignored) {
        }
        return model;
    }

    /**
     * Replaces the sprites of the item model's quads when a CIT rule names a {@code texture}.
     * Called by the patched {@code ItemModelResolver.appendItemLayers} after the model updated the
     * output state. The UVs are moved from the original sprite to the replacement sprite.
     */
    public static void applyTexture(ItemStackRenderState output, ItemStack stack,
                                    ItemDisplayContext context, Level level, ItemOwner owner) {
        if (!enabled || output == null || stack == null || stack.isEmpty()) return;
        Rule rule;
        try {
            ensureScanned();
            rule = best(stack, context, level, owner);
        } catch (Throwable t) {
            return;
        }
        if (rule == null || rule.texture == null) return;
        try {
            boolean[] replaced = {false};
            output.vbvCitRemap(quad -> {
                Identifier atlas = quad.materialInfo().sprite() == null
                    ? null : quad.materialInfo().sprite().atlasLocation();
                TextureAtlasSprite sprite = sprite(rule.texture, rule.namespace, atlas);
                if (sprite == null) return quad;
                replaced[0] = true;
                return remap(quad, sprite);
            });
            if (!replaced[0]) {
                note("texture '" + rule.texture + "' from " + rule.source
                    + " is not in the block/item atlas; it is left unchanged");
            }
        } catch (Throwable t) {
            note("could not apply " + rule.source + ": " + t);
        }
    }

    /** Remaps one quad from its baked sprite to the CIT sprite, keeping geometry and tint. */
    static BakedQuad remap(BakedQuad quad, TextureAtlasSprite sprite) {
        if (quad == null || sprite == null) return quad;
        BakedQuad.MaterialInfo info = quad.materialInfo();
        TextureAtlasSprite old = info.sprite();
        if (old == null || old == sprite) return quad;
        float ou0 = old.getU0();
        float ou1 = old.getU1();
        float ov0 = old.getV0();
        float ov1 = old.getV1();
        if (ou1 == ou0 || ov1 == ov0) return quad;
        float su0 = sprite.getU0();
        float su1 = sprite.getU1();
        float sv0 = sprite.getV0();
        float sv1 = sprite.getV1();
        long uv0 = remapUv(quad.packedUV0(), ou0, ou1, ov0, ov1, su0, su1, sv0, sv1);
        long uv1 = remapUv(quad.packedUV1(), ou0, ou1, ov0, ov1, su0, su1, sv0, sv1);
        long uv2 = remapUv(quad.packedUV2(), ou0, ou1, ov0, ov1, su0, su1, sv0, sv1);
        long uv3 = remapUv(quad.packedUV3(), ou0, ou1, ov0, ov1, su0, su1, sv0, sv1);
        ChunkSectionLayer layer = ChunkSectionLayer.byTransparency(sprite.transparency());
        boolean blocks = sprite.atlasLocation().equals(TextureAtlas.LOCATION_BLOCKS);
        var renderType = sprite.transparency().hasTranslucent()
            ? (blocks ? Sheets.translucentBlockItemSheet() : Sheets.translucentItemSheet())
            : (blocks ? Sheets.cutoutBlockItemSheet() : Sheets.cutoutItemSheet());
        return new BakedQuad(quad.position0(), quad.position1(), quad.position2(), quad.position3(),
            uv0, uv1, uv2, uv3, quad.direction(),
            new BakedQuad.MaterialInfo(sprite, layer, renderType,
                info.itemGlintRenderType(), info.itemGlintSpecialRenderType(), info.tintIndex(),
                info.shadeDirectionOverride(), info.lightEmission()));
    }

    private static long remapUv(long packed, float ou0, float ou1, float ov0, float ov1,
                                float su0, float su1, float sv0, float sv1) {
        float u = UVPair.unpackU(packed);
        float v = UVPair.unpackV(packed);
        float nu = su0 + (u - ou0) / (ou1 - ou0) * (su1 - su0);
        float nv = sv0 + (v - ov0) / (ov1 - ov0) * (sv1 - sv0);
        return UVPair.pack(nu, nv);
    }

    private static TextureAtlasSprite sprite(String raw, String defaultNamespace, Identifier preferredAtlas) {
        Identifier id = resolve(raw, defaultNamespace, false);
        if (id == null) return null;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) return null;
        Identifier preferred = atlasId(preferredAtlas);
        for (Identifier atlasId : new Identifier[]{preferred, AtlasIds.BLOCKS, AtlasIds.ITEMS}) {
            if (atlasId == null) continue;
            try {
                TextureAtlas atlas = minecraft.getAtlasManager().getAtlasOrThrow(atlasId);
                TextureAtlasSprite sprite = atlas.getSprite(id);
                if (sprite != null && sprite != atlas.missingSprite() && sprite.contents() != null) {
                    return sprite;
                }
            } catch (Throwable ignored) {
                // An unknown atlas id is skipped; the two known atlases are tried next.
            }
        }
        return null;
    }

    /** A sprite records its atlas texture id; AtlasManager expects the atlas definition id. */
    private static Identifier atlasId(Identifier spriteAtlasLocation) {
        if (spriteAtlasLocation == null) return null;
        if (spriteAtlasLocation.equals(TextureAtlas.LOCATION_BLOCKS)) return AtlasIds.BLOCKS;
        if (spriteAtlasLocation.equals(TextureAtlas.LOCATION_ITEMS)) return AtlasIds.ITEMS;
        return spriteAtlasLocation;
    }

    /**
     * Turns a CIT texture/model path into an id. Textures are atlas sprite ids, so the
     * {@code textures/} prefix and {@code .png} suffix are removed; a bare name gets {@code item/}.
     */
    static Identifier resolve(String raw, String defaultNamespace, boolean model) {
        if (raw == null) return null;
        String text = raw.trim().replace('\\', '/');
        if (text.isEmpty()) return null;
        if (text.endsWith(".png")) text = text.substring(0, text.length() - 4);
        if (text.startsWith("textures/")) text = text.substring("textures/".length());
        String namespace = defaultNamespace == null ? "minecraft" : defaultNamespace;
        int colon = text.indexOf(':');
        if (colon >= 0) {
            namespace = text.substring(0, colon);
            text = text.substring(colon + 1);
            if (text.startsWith("textures/")) text = text.substring("textures/".length());
        }
        while (text.startsWith("/")) text = text.substring(1);
        if (text.isEmpty()) return null;
        if (!text.contains("/")) text = "item/" + text;
        return Identifier.tryParse(namespace + ":" + text);
    }

    // ------------------------------------------------------------------------------------------------
    // Scanning.

    private static void ensureScanned() {
        Minecraft minecraft = Minecraft.getInstance();
        ResourceManager manager = minecraft == null ? null : minecraft.getResourceManager();
        if (manager == null || manager == scannedManager) return;
        synchronized (LOCK) {
            if (manager == scannedManager) return;
            Scan scan;
            try {
                scan = scan(manager);
            } catch (Throwable t) {
                scan = new Scan(List.of(), 0, List.of("could not read optifine/cit: " + t));
            }
            rules = scan.rules;
            skippedRules = scan.skipped;
            synchronized (NOTES) {
                NOTES.clear();
            }
            for (String message : scan.notes) note(message);
            scannedManager = manager;
            if (!scan.rules.isEmpty() || scan.skipped > 0) {
                log(scan.rules.size() + " CIT rule(s) loaded"
                    + (scan.skipped > 0 ? ", " + scan.skipped + " skipped" : ""));
            }
            for (String message : scan.notes) log(message);
        }
    }

    private static Scan scan(ResourceManager manager) {
        Map<Identifier, Resource> files = new LinkedHashMap<>();
        files.putAll(manager.listResources("optifine/cit", id -> id.getPath().endsWith(".properties")));
        files.putAll(manager.listResources("mcpatcher/cit", id -> id.getPath().endsWith(".properties")));
        List<Identifier> ids = new ArrayList<>(files.keySet());
        ids.sort(Comparator.comparing(Identifier::toString));
        List<Rule> loaded = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        int skipped = 0;
        int totalBytes = 0;
        boolean capped = false;
        boolean sizeCapped = false;
        for (Identifier id : ids) {
            if (loaded.size() >= MAX_RULES) {
                capped = true;
                break;
            }
            if (totalBytes >= MAX_TOTAL_PROPERTIES_BYTES) {
                sizeCapped = true;
                break;
            }
            Resource resource = files.get(id);
            if (resource == null) continue;
            try {
                String text = read(resource);
                if (text == null) {
                    skipped++;
                    continue;
                }
                totalBytes += text.length();
                if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
                Properties properties = new Properties();
                properties.load(new StringReader(text));
                Rule rule = Rule.parse(id.toString(), id.getNamespace(), properties);
                if (rule == null) {
                    skipped++;
                    continue;
                }
                if (rule.unsupported != null) {
                    skipped++;
                    if (notes.size() < MAX_REPORTED_NOTES) {
                        notes.add(rule.source + " skipped: " + rule.unsupported);
                    }
                    continue;
                }
                loaded.add(rule);
            } catch (Throwable t) {
                skipped++;
                if (notes.size() < MAX_REPORTED_NOTES) notes.add(id + " could not be read: " + t.getMessage());
            }
        }
        if (capped) notes.add("only the first " + MAX_RULES + " CIT rules were read");
        if (sizeCapped) notes.add("CIT properties over " + MAX_TOTAL_PROPERTIES_BYTES + " bytes were ignored");
        if (ids.isEmpty()) notes.clear();
        return new Scan(List.copyOf(loaded), skipped, List.copyOf(notes));
    }

    private static String read(Resource resource) throws Exception {
        try (InputStream input = resource.open()) {
            // TeaVM does not provide InputStream.readNBytes in every runtime, so read by hand.
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(4096);
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) >= 0) {
                total += read;
                if (total > MAX_PROPERTIES_BYTES) return null;
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Re-reads the CIT rules on the resource-reload thread. The old rules stay in place while the
     * scan runs, so a reload never makes matching items flash their vanilla texture.
     */
    public static void reload(ResourceManager manager) {
        if (manager == null || !enabled) return;
        synchronized (LOCK) {
            try {
                Scan scan = scan(manager);
                rules = scan.rules;
                skippedRules = scan.skipped;
                synchronized (NOTES) {
                    NOTES.clear();
                }
                for (String message : scan.notes) note(message);
                scannedManager = manager;
                for (String message : scan.notes) log(message);
            } catch (Throwable t) {
                rules = List.of();
                skippedRules = 0;
                note("could not read optifine/cit: " + t);
                scannedManager = manager;
            }
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Matching.

    private static Rule best(ItemStack stack, ItemDisplayContext context, Level level, ItemOwner owner) {
        Rule best = null;
        Identifier itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (itemId == null) return null;
        List<Rule> snapshot = rules;
        for (Rule rule : snapshot) {
            if (!rule.matches(stack, itemId, context, level, owner)) continue;
            if (best == null || rule.weight > best.weight) best = rule;
        }
        return best;
    }

    private static boolean idMatch(String pattern, String actual) {
        if (pattern == null || actual == null) return false;
        String want = pattern.trim().toLowerCase(Locale.ROOT);
        String have = actual.toLowerCase(Locale.ROOT);
        if (want.isEmpty()) return false;
        if (!want.contains(":")) want = "minecraft:" + want;
        if ("*".equals(want) || "*:*".equals(want)) return true;
        if (want.endsWith("*")) return have.startsWith(want.substring(0, want.length() - 1));
        return have.equals(want);
    }

    private static String textOf(net.minecraft.network.chat.Component component) {
        return component == null ? "" : component.getString();
    }

    private static boolean textMatch(String pattern, String actual) {
        if (pattern == null || actual == null) return false;
        boolean negated = pattern.startsWith("!");
        String want = negated ? pattern.substring(1) : pattern;
        boolean matched = glob(want, actual);
        return negated != matched;
    }

    /** A small {@code *}/{@code ?} glob matcher; no regular expressions are compiled. */
    private static boolean glob(String pattern, String text) {
        int p = 0;
        int t = 0;
        int star = -1;
        int mark = 0;
        while (t < text.length()) {
            if (p < pattern.length() && (pattern.charAt(p) == '?' || pattern.charAt(p) == text.charAt(t))) {
                p++;
                t++;
            } else if (p < pattern.length() && pattern.charAt(p) == '*') {
                star = p++;
                mark = t;
            } else if (star >= 0) {
                p = star + 1;
                t = ++mark;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') p++;
        return p == pattern.length();
    }

    // ------------------------------------------------------------------------------------------------
    // Parsed rule.

    static final class Rule {
        final String source;
        final String namespace;
        final int weight;
        final List<String> items;
        final String texture;
        final String model;
        final List<String> hand;
        final List<String> weather;
        final List<String> biomes;
        final List<String> mobs;
        final List<String> professions;
        final List<IntRange> heights;
        final IntRange damage;
        final int damageMask;
        final IntRange stackSize;
        final List<Enchant> enchantments;
        final Map<String, String> nbt;
        final String unsupported;

        private Rule(String source, String namespace, int weight, List<String> items, String texture,
                     String model, List<String> hand, List<String> weather, List<String> biomes,
                     List<String> mobs, List<String> professions, List<IntRange> heights,
                     IntRange damage, int damageMask, IntRange stackSize, List<Enchant> enchantments,
                     Map<String, String> nbt, String unsupported) {
            this.source = source;
            this.namespace = namespace;
            this.weight = weight;
            this.items = items;
            this.texture = texture;
            this.model = model;
            this.hand = hand;
            this.weather = weather;
            this.biomes = biomes;
            this.mobs = mobs;
            this.professions = professions;
            this.heights = heights;
            this.damage = damage;
            this.damageMask = damageMask;
            this.stackSize = stackSize;
            this.enchantments = enchantments;
            this.nbt = nbt;
            this.unsupported = unsupported;
        }

        static Rule parse(String source, String namespace, Properties properties) {
            String type = value(properties, "type");
            if (!type.isEmpty() && !"item".equals(type.toLowerCase(Locale.ROOT))) {
                return skipped(source, type + " CIT (only item CIT is ported)");
            }
            List<String> items = split(value(properties, "items"));
            if (items.isEmpty()) return null;
            String texture = value(properties, "texture");
            String model = value(properties, "model");
            if (texture.isEmpty() && model.isEmpty()) {
                return skipped(source, "no texture or model");
            }
            int weight = integer(value(properties, "weight", value(properties, "priority", "0")), 0);
            List<String> hand = split(value(properties, "hand"));
            if (hand.isEmpty()) hand = List.of("any");
            List<String> weather = split(value(properties, "weather"));
            List<String> biomes = split(value(properties, "biomes"));
            List<String> mobs = split(value(properties, "mobs"));
            List<String> professions = split(value(properties, "professions"));
            List<IntRange> heights = ranges(value(properties, "heights"), true);
            IntRange damage = range(value(properties, "damage"));
            int damageMask = integer(value(properties, "damageMask", "-1"), -1);
            IntRange stackSize = range(value(properties, "stackSize"));
            List<Enchant> enchantments = enchants(value(properties, "enchantments"));
            Map<String, String> nbt = new LinkedHashMap<>();
            String unsupported = null;
            for (String key : properties.stringPropertyNames()) {
                if (!key.toLowerCase(Locale.ROOT).startsWith("nbt.")) continue;
                String path = key.substring(4).toLowerCase(Locale.ROOT);
                if (!path.equals("display.name") && !path.equals("display.lore")
                    && !path.startsWith("display.lore.")
                    && !path.equals("custommodeldata") && !path.equals("damage")
                    && !path.equals("unbreakable")) {
                    unsupported = "nbt." + path + " is not read";
                    break;
                }
                nbt.put(path, properties.getProperty(key));
            }
            for (String key : properties.stringPropertyNames()) {
                String lower = key.toLowerCase(Locale.ROOT);
                if (lower.startsWith("texture.") && !"texture".equals(lower)) {
                    unsupported = "texture layers are not read";
                    break;
                }
                if (lower.equals("enchantmentids") || lower.equals("enchantmentlevels")
                    || lower.startsWith("pattern") || lower.startsWith("ipattern")
                    || lower.startsWith("slots")) {
                    unsupported = lower + " is not read";
                    break;
                }
            }
            if (unsupported != null) return skipped(source, unsupported);
            return new Rule(source, namespace, weight, List.copyOf(items),
                texture.isEmpty() ? null : texture, model.isEmpty() ? null : model,
                List.copyOf(hand), List.copyOf(weather), List.copyOf(biomes), List.copyOf(mobs),
                List.copyOf(professions), List.copyOf(heights), damage, damageMask, stackSize,
                List.copyOf(enchantments), Map.copyOf(nbt), null);
        }

        private static Rule skipped(String source, String why) {
            return new Rule(source, "minecraft", 0, List.of(), null, null, List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), null, -1, null, List.of(), Map.of(), why);
        }

        boolean matches(ItemStack stack, Identifier id, ItemDisplayContext context, Level level, ItemOwner owner) {
            if (!enabled || stack == null || stack.isEmpty() || id == null) return false;
            boolean itemMatch = false;
            String itemKey = id.toString();
            for (String item : items) {
                if (idMatch(item, itemKey)) {
                    itemMatch = true;
                    break;
                }
            }
            if (!itemMatch) return false;

            int damageValue = stack.getDamageValue();
            if (damageMask >= 0) damageValue &= damageMask;
            if (damage != null && !damage.matches(damageValue, stack.getMaxDamage())) return false;
            if (stackSize != null && !stackSize.matches(stack.getCount(), 1)) return false;
            if (!handMatches(context)) return false;

            if (!weather.isEmpty()) {
                boolean rain = level != null && level.isRaining();
                boolean thunder = level != null && level.isThundering();
                boolean allowed = false;
                for (String mode : weather) {
                    String key = mode.toLowerCase(Locale.ROOT);
                    if (key.equals("clear") && !rain && !thunder) allowed = true;
                    if (key.equals("rain") && rain) allowed = true;
                    if (key.equals("thunder") && thunder) allowed = true;
                }
                if (!allowed) return false;
            }

            LivingEntity living = owner == null ? null : owner.asLivingEntity();
            if (!biomes.isEmpty()) {
                if (level == null || owner == null) return false;
                String biome = biomeKey(level, owner.position());
                if (!anyId(biomes, biome)) return false;
            }
            if (!heights.isEmpty()) {
                if (owner == null) return false;
                double y = owner.position().y;
                boolean allowed = false;
                for (IntRange range : heights) if (range.matches(y)) allowed = true;
                if (!allowed) return false;
            }
            if (!mobs.isEmpty()) {
                if (living == null) return false;
                EntityType<?> type = living.getType();
                Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(type);
                if (key == null || !anyId(mobs, key.toString())) return false;
            }
            if (!professions.isEmpty()) {
                if (!(living instanceof Villager villager)) return false;
                Identifier key = BuiltInRegistries.VILLAGER_PROFESSION.getKey(
                    villager.getVillagerData().profession().value());
                if (key == null || !anyId(professions, key.toString())) return false;
            }

            ItemEnchantments enchantments = stack.getEnchantments();
            for (Enchant wanted : this.enchantments) {
                boolean found = false;
                for (var entry : enchantments.entrySet()) {
                    Holder<Enchantment> holder = entry.getKey();
                    Identifier key = holder.unwrapKey().map(k -> k.identifier()).orElse(null);
                    if (key == null || !idMatch(wanted.id, key.toString())) continue;
                    if (wanted.matches(entry.getIntValue())) {
                        found = true;
                        break;
                    }
                }
                if (found == wanted.negated) return false;
            }

            for (Map.Entry<String, String> entry : nbt.entrySet()) {
                String path = entry.getKey();
                String pattern = entry.getValue();
                if (path.equals("display.name")) {
                    if (!textMatch(pattern, textOf(stack.getCustomName()))) return false;
                } else if (path.equals("display.lore")) {
                    ItemLore lore = stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
                    boolean any = false;
                    for (var line : lore.lines()) if (textMatch(pattern, textOf(line))) any = true;
                    if (!any) return false;
                } else if (path.startsWith("display.lore.")) {
                    int index;
                    try {
                        index = Integer.parseInt(path.substring("display.lore.".length()));
                    } catch (RuntimeException ignored) {
                        return false;
                    }
                    ItemLore lore = stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
                    if (index < 0 || index >= lore.lines().size()) return false;
                    if (!textMatch(pattern, textOf(lore.lines().get(index)))) return false;
                } else if (path.equals("custommodeldata")) {
                    var data = stack.get(DataComponents.CUSTOM_MODEL_DATA);
                    boolean any = false;
                    if (data != null) {
                        for (String text : data.strings()) if (textMatch(pattern, text)) any = true;
                        for (float value : data.floats()) if (textMatch(pattern, Float.toString(value))) any = true;
                    }
                    if (!any) return false;
                } else if (path.equals("damage")) {
                    if (!textMatch(pattern, Integer.toString(stack.getDamageValue()))) return false;
                } else if (path.equals("unbreakable")) {
                    boolean actual = stack.has(DataComponents.UNBREAKABLE);
                    boolean want = !"false".equalsIgnoreCase(pattern) && !"0".equals(pattern);
                    if (actual != want) return false;
                }
            }
            return true;
        }

        private boolean handMatches(ItemDisplayContext context) {
            if (hand.isEmpty() || hand.contains("any")) return true;
            boolean main = context == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
            boolean off = context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            for (String mode : hand) {
                String key = mode.toLowerCase(Locale.ROOT);
                if (key.equals("main") && main) return true;
                if (key.equals("off") && off) return true;
            }
            return false;
        }

        private static String biomeKey(Level level, Vec3 position) {
            try {
                return level.getBiome(BlockPos.containing(position)).unwrapKey()
                    .map(key -> key.identifier().toString()).orElse("");
            } catch (Throwable ignored) {
                return "";
            }
        }

        private static boolean anyId(List<String> patterns, String actual) {
            boolean positive = false;
            boolean hasPositive = false;
            for (String pattern : patterns) {
                if (pattern.startsWith("!")) {
                    if (idMatch(pattern.substring(1), actual)) return false;
                } else {
                    hasPositive = true;
                    if (idMatch(pattern, actual)) positive = true;
                }
            }
            return !hasPositive || positive;
        }
    }

    /** One damage/stack-size condition, optionally a percentage of the maximum. */
    record IntRange(int low, int high, boolean percent) {
        boolean matches(int value, int max) {
            if (percent) {
                if (max <= 0) return false;
                int scaled = value * 100 / max;
                return scaled >= low && scaled <= high;
            }
            return value >= low && value <= high;
        }

        boolean matches(double value) {
            return value >= low && value <= high;
        }

        static IntRange parse(String raw, boolean allowPercent) {
            if (raw == null) return null;
            String text = raw.trim();
            if (text.isEmpty()) return null;
            boolean percent = allowPercent && text.endsWith("%");
            if (percent) text = text.substring(0, text.length() - 1);
            int dash = text.indexOf('-', 1);
            try {
                int low;
                int high;
                if (dash > 0) {
                    low = Integer.parseInt(text.substring(0, dash).trim());
                    high = Integer.parseInt(text.substring(dash + 1).trim());
                } else {
                    low = high = Integer.parseInt(text.trim());
                }
                return new IntRange(Math.min(low, high), Math.max(low, high), percent);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    /** One enchantment condition: level -1 means any level; range low/high otherwise. */
    record Enchant(String id, int low, int high, boolean negated) {
        boolean matches(int level) {
            return low < 0 || (level >= low && level <= high);
        }
    }

    private static List<Enchant> enchants(String raw) {
        List<Enchant> out = new ArrayList<>();
        for (String token : split(raw)) {
            boolean negated = token.startsWith("!");
            String text = negated ? token.substring(1) : token;
            int levelLow = -1;
            int levelHigh = -1;
            int colon = text.lastIndexOf(':');
            if (colon > 0) {
                String level = text.substring(colon + 1);
                int dash = level.indexOf('-', 1);
                try {
                    if (dash > 0) {
                        levelLow = Integer.parseInt(level.substring(0, dash));
                        levelHigh = Integer.parseInt(level.substring(dash + 1));
                    } else {
                        levelLow = levelHigh = Integer.parseInt(level);
                    }
                    text = text.substring(0, colon);
                } catch (RuntimeException ignored) {
                    levelLow = levelHigh = -1;
                }
            }
            String id = text.contains(":") ? text : "minecraft:" + text;
            out.add(new Enchant(id, levelLow, levelHigh, negated));
        }
        return out;
    }

    private static List<IntRange> ranges(String raw, boolean allowPercent) {
        List<IntRange> out = new ArrayList<>();
        for (String token : split(raw)) {
            IntRange range = IntRange.parse(token, allowPercent);
            if (range != null) out.add(range);
        }
        return out;
    }

    private static IntRange range(String raw) {
        return IntRange.parse(raw, true);
    }

    private static List<String> split(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        for (String token : raw.trim().split("[,\\s]+")) {
            if (!token.isEmpty()) out.add(token);
        }
        return out;
    }

    private static String value(Properties properties, String key) {
        return value(properties, key, "");
    }

    private static String value(Properties properties, String key, String fallback) {
        String value = properties.getProperty(key);
        return value == null ? fallback : value.trim();
    }

    private static int integer(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            String text = raw.trim().toLowerCase(Locale.ROOT);
            return text.startsWith("0x") ? Integer.parseInt(text.substring(2), 16) : Integer.parseInt(text);
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static void log(String message) {
        System.out.println(LOG + message);
    }

    private record Scan(List<Rule> rules, int skipped, List<String> notes) {}
}
