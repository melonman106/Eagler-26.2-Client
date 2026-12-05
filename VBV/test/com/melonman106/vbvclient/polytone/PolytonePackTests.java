package com.melonman106.vbvclient.polytone;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.melonman106.vbvclient.VBVPolytoneBiomes;
import com.melonman106.vbvclient.VBVPolytoneMeta;
import com.melonman106.vbvclient.VBVPolytoneParticles;
import java.util.List;

/** Plain-JVM checks for the non-colour parts of the Polytone pack format. */
public final class PolytonePackTests {
    private static int checks;
    private static int failed;

    private PolytonePackTests() {}

    public static void main(String[] args) {
        configsAndOverlays();
        particles();
        biomeModifiers();
        System.out.println(checks + " checks, " + failed + " failed");
        if (failed != 0) System.exit(1);
    }

    private static void configsAndOverlays() {
        JsonObject config = obj("""
            { "default_value": "§aON", "allowed_values": ["§aON", "§cOFF"] }
            """);
        VBVPolytoneMeta.ConfigEntry entry = VBVPolytoneMeta.parseConfig(
            "test:polytone/config_entries/fx.json", config);
        eq("test:fx", entry.id, "config id is namespace and file name");
        eq("§aON", entry.defaultValue, "config default");
        eq(2, entry.allowed.size(), "allowed values");
        VBVPolytoneMeta.register(entry);

        JsonObject meta = obj("""
            { "overlays": { "entries": [
              { "directory": "opt_fx", "polytone_condition": "config('test:fx') == '§aON'", "formats": [0, 0] },
              { "directory": "opt_off", "polytone_condition": "config('test:fx') == '§cOFF'", "formats": [0, 0] },
              { "directory": "opt_missing", "polytone_condition": "config('test:missing') == '§aON'", "formats": [0, 0] }
            ] } }
            """);
        eq(List.of("opt_fx"), VBVPolytoneMeta.activeOverlays(meta), "only the matching overlay is selected");
    }

    private static void particles() {
        VBVPolytoneParticles.Definition definition = VBVPolytoneParticles.parseDefinition(
            "test:polytone/custom_particles/pollen.json", obj("""
                { "has_physics": true, "render_type": "translucent", "random_sprite": true,
                  "initializer": { "lifetime": "20 + rand()*5", "alpha": "0.5" },
                  "ticker": { "dx": "DX * 0.9", "remove_condition": "AGE > 10" },
                  "colormap": "test:grass" }
                """));
        eq("test:pollen", definition.id, "particle id");
        eq(true, definition.hasPhysics, "physics flag");
        eq("test:grass", definition.colormap, "colormap id");
        eq(2, definition.initializer.size(), "initializer entries");
        eq(2, definition.ticker.size(), "ticker entries");

        VBVPolytoneParticles.Definition weather = VBVPolytoneParticles.parseDefinition(
            "test:polytone/custom_particles/rain.json", obj("""
                { "type": "gpu", "fade": [0.4, 0.2], "force_spawn": true,
                  "rotation_mode": "movement_aligned", "frames": 4,
                  "area": { "size": [6, 6, 6], "count": 2 } }
                """));
        eq(0.4, weather.fadeIn, "fade in fraction");
        eq(0.2, weather.fadeOut, "fade out fraction");
        eq(2, weather.areaCount, "area count");
        eq(6.0, weather.areaSize[0], "area width");
        eq(true, weather.forceSpawn, "force spawn");
        eq("movement_aligned", weather.rotationMode, "rotation mode");

        List<String> textures = VBVPolytoneParticles.parseTextureList(obj("""
            { "textures": ["test:particle/one", { "path": "test:particle/two" }] }
            """));
        eq(List.of("test:particle/one", "test:particle/two"), textures, "texture list");

        VBVPolytoneParticles.Rule rule = VBVPolytoneParticles.parseRule(
            "test:polytone/block_modifiers/leaves.json", obj("""
                { "targets": ["#minecraft:leaves", "minecraft:oak_leaves"],
                  "spawn_particles_on_break": false,
                  "particle_emitters": [ { "particle": "test:pollen", "chance": "0.5" } ] }
                """), false);
        eq(List.of("minecraft:oak_leaves"), rule.targets, "block target");
        eq(List.of("minecraft:leaves"), rule.tags, "block tag target");
        eq(false, rule.spawnParticlesOnBreak, "break flag");
        eq(1, rule.emitters.size(), "block emitter");
    }

    private static void biomeModifiers() {
        VBVPolytoneBiomes.Rule rule = VBVPolytoneBiomes.parse(
            "config:polytone/biome_modifiers/snowy.json", obj("""
                { "targets": ["minecraft:snowy_plains", "minecraft:ice_spikes"],
                  "attributes_modifiers": { "base": {
                    "minecraft:visual/fog_color": "test:snowy_fog",
                    "visual/fog_start_distance": "16"
                  } } }
                """));
        eq("config:snowy", rule.id, "biome modifier id");
        eq(2, rule.targets.size(), "biome targets");
        eq(List.of("test:snowy_fog"), List.of(rule.get("minecraft:visual/fog_color").get(0).argument),
            "fog colour argument");
        eq("16", rule.get("visual/fog_start_distance").get(0).argument, "fog distance argument");
    }

    private static JsonObject obj(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static void eq(Object expected, Object actual, String message) {
        checks++;
        if (expected == null ? actual == null : expected.equals(actual)) return;
        failed++;
        System.out.println("FAIL: " + message + " (expected " + expected + ", got " + actual + ")");
    }
}
