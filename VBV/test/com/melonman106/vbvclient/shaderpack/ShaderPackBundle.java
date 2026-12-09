package com.melonman106.vbvclient.shaderpack;

import com.melonman106.vbvclient.shaderpack.plan.Caps;
import com.melonman106.vbvclient.shaderpack.plan.PassPlan;
import com.melonman106.vbvclient.shaderpack.plan.PassPlanner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Test tool: writes the pass plan of one dimension of a shader pack, with every translated program and the pack's textures,
 * as one JSON file for the stand-alone runner ({@code shaderpack_runner}), using {@link PackBundle}. Nothing is kept anywhere else.
 *
 * <pre>java ShaderPackBundle pack.zip bundle.json [--dim world0] [--set OPTION=VALUE]... [--profile NAME] [--caps core]</pre>
 *
 * The plan is made for a browser with the usual extensions; the runner looks at the formats' {@code chain} and picks its own.
 */
public final class ShaderPackBundle {
    private ShaderPackBundle() {}

    /** Block names the runner's scene uses, and the ids the pack gives them. */
    private static final String[] BLOCKS = {"stone", "grass_block", "dirt", "sand", "oak_log", "oak_leaves", "oak_planks", "glowstone", "iron_block",
        "gold_block", "water", "glass", "torch", "lava", "netherrack", "sea_lantern"};

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            System.err.println("usage: ShaderPackBundle pack.zip bundle.json [--dim world0] [--set OPTION=VALUE]... [--profile NAME] [--caps core]");
            System.exit(2);
        }
        String dim = "world0";
        String profile = null;
        Caps caps = Caps.typicalBrowser();
        List<String> sets = new ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--dim": dim = args[++i]; break;
                case "--set": sets.add(args[++i]); break;
                case "--profile": profile = args[++i]; break;
                case "--caps": caps = args[++i].equals("core") ? Caps.core() : Caps.typicalBrowser(); break;
                default: throw new IllegalArgumentException("unknown argument " + args[i]);
            }
        }
        ShaderPack pack = ShaderPack.loadZip(Files.readAllBytes(Paths.get(args[0])));
        if (profile != null) pack.options.applyProfile(profile, pack.properties().profiles());
        for (String s : sets) {
            int eq = s.indexOf('=');
            if (eq < 0 || !pack.options.set(s.substring(0, eq), s.substring(eq + 1))) throw new IllegalArgumentException("cannot set " + s);
        }
        PassPlan plan = PassPlanner.plan(pack, dim, caps);
        Files.write(Paths.get(args[1]), PackBundle.json(pack, plan, Arrays.asList(BLOCKS)).getBytes(StandardCharsets.UTF_8));
        System.out.println("bundle: " + plan.passes.size() + " passes, " + plan.buffers.size() + " buffers, " + plan.problems.size() + " problems");
        for (String p : plan.problems) System.out.println("  problem: " + p);
    }
}
