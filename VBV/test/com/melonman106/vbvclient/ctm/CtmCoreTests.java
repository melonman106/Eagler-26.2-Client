package com.melonman106.vbvclient.ctm;

import com.melonman106.vbvclient.VBVCtmCore;
import java.util.List;

/** Plain-JVM checks for {@link VBVCtmCore}. Run with VBV/test/run-ctm-core-tests.sh. */
public final class CtmCoreTests {
    private CtmCoreTests() {}

    static int checks;
    static int failures;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    static void eq(Object expected, Object actual, String what) {
        check(expected == null ? actual == null : expected.equals(actual),
            what + " (expected " + expected + ", got " + actual + ")");
    }

    public static void main(String[] args) {
        table();
        tileLists();
        matchTiles();
        faces();
        connections();

        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) {
            System.exit(1);
        }
    }

    static void table() {
        eq(256, VBVCtmCore.SPRITE_INDEX_MAP.length, "the 8-bit table has 256 entries");
        boolean[] seen = new boolean[47];
        int distinct = 0;
        for (int value : VBVCtmCore.SPRITE_INDEX_MAP) {
            if (value < 0 || value >= 47) {
                check(false, "tile index out of range: " + value);
                continue;
            }
            if (!seen[value]) {
                seen[value] = true;
                distinct++;
            }
        }
        eq(47, distinct, "the table uses all 47 tiles");
        eq(0, VBVCtmCore.tile(0), "isolated face");
        eq(3, VBVCtmCore.tile(1), "one neighbour");
        eq(12, VBVCtmCore.tile(4), "the second neighbour");
        eq(26, VBVCtmCore.tile(255), "fully connected face");
    }

    static void tileLists() {
        List<VBVCtmCore.TileRef> range = VBVCtmCore.tiles("0-46", "optifine/ctm/stone", "minecraft");
        eq(47, range.size(), "0-46 expands to 47 tiles");
        eq("minecraft", range.get(0).namespace(), "tile namespace");
        eq("optifine/ctm/stone/0.png", range.get(0).path(), "first tile path");
        eq("optifine/ctm/stone/46.png", range.get(46).path(), "last tile path");
        check(!range.get(0).fallback() && !range.get(0).skip(), "a normal tile is used");

        List<VBVCtmCore.TileRef> mixed = VBVCtmCore.tiles("0-4 5 some/other/name.png", "optifine/ctm/stone", "minecraft");
        eq(7, mixed.size(), "ranges, numbers and paths mix");
        eq("optifine/ctm/stone/5.png", mixed.get(5).path(), "a single number is still a tile");
        eq("optifine/ctm/stone/some/other/name.png", mixed.get(6).path(), "a relative path stays under the properties folder");

        eq("optifine/ctm/stone/x.png", VBVCtmCore.tiles("./x.png", "optifine/ctm/stone", "minecraft").get(0).path(),
            "./ is relative to the properties folder");
        eq("optifine/tiles/x.png", VBVCtmCore.tiles("~/tiles/x.png", "optifine/ctm/stone", "minecraft").get(0).path(),
            "~/ is under optifine");
        eq("textures/block/stone.png", VBVCtmCore.tiles("textures/block/stone.png", "optifine/ctm/stone", "minecraft").get(0).path(),
            "a textures path is kept");
        VBVCtmCore.TileRef namespaced = VBVCtmCore.tiles("minecraft:stone", "optifine/ctm/stone", "minecraft").get(0);
        eq("minecraft", namespaced.namespace(), "a namespaced tile keeps its namespace");
        eq("textures/block/stone.png", namespaced.path(), "a namespaced name resolves under textures/block");

        List<VBVCtmCore.TileRef> special = VBVCtmCore.tiles("<default> <skip>", "optifine/ctm/stone", "minecraft");
        check(special.get(0).fallback(), "<default> is a fallback tile");
        check(special.get(1).skip(), "<skip> is a skipped tile");
    }

    static void matchTiles() {
        eq("block/stone", VBVCtmCore.matchTiles("stone", "optifine/ctm/stone", "minecraft").get(0).path(),
            "a bare name is under block/");
        eq("block/stone", VBVCtmCore.matchTiles("textures/block/stone.png", "optifine/ctm/stone", "minecraft").get(0).path(),
            "textures/ and .png are stripped for matchTiles");
        eq("block/stone", VBVCtmCore.matchTiles("minecraft:stone", "optifine/ctm/stone", "minecraft").get(0).path(),
            "a namespaced bare name is under block/");
        eq("block/stone", VBVCtmCore.matchTiles("minecraft:block/stone", "optifine/ctm/stone", "minecraft").get(0).path(),
            "a namespaced block path is kept");
        eq("block/stone", VBVCtmCore.matchTiles("block/stone", "optifine/ctm/stone", "minecraft").get(0).path(),
            "an explicit block/ path is kept");
        eq(0, VBVCtmCore.matchTiles("optifine/ctm/x/0.png", "optifine/ctm/stone", "minecraft").size(),
            "texture-of-texture matching is skipped");
    }

    static void faces() {
        eq(0x3F, VBVCtmCore.faces(null), "no faces means all faces");
        eq(0x3F, VBVCtmCore.faces("all"), "all means all faces");
        eq(60, VBVCtmCore.faces("sides"), "sides is north, south, east and west");
        eq(6, VBVCtmCore.faces("top north"), "a list of faces is combined");
        eq(0, VBVCtmCore.faces("sideways"), "an unknown face matches nothing");
    }

    static void connections() {
        eq(255, VBVCtmCore.connectionMask(new boolean[]{true, true, true, true}, new boolean[]{true, true, true, true}),
            "all eight neighbours");
        eq(0, VBVCtmCore.connectionMask(new boolean[]{false, false, false, false}, new boolean[]{true, true, true, true}),
            "no cardinal neighbour means no connection");
        eq(1, VBVCtmCore.connectionMask(new boolean[]{true, false, false, false}, new boolean[]{true, true, true, true}),
            "one cardinal neighbour");
        eq(7, VBVCtmCore.connectionMask(new boolean[]{true, true, false, false}, new boolean[]{true, true, true, true}),
            "two neighbouring cardinals also set their diagonal");
        eq(85, VBVCtmCore.connectionMask(new boolean[]{true, true, true, true}, new boolean[]{false, false, false, false}),
            "four cardinals without diagonals");
    }
}
