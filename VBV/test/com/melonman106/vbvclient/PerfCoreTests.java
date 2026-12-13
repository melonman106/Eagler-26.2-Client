package com.melonman106.vbvclient;

/**
 * Plain-JVM checks for the game-free cores: frame-budget and heap-fit maths, and the settings-text escaping.
 * None of those classes imports a game type, so this runs without the Minecraft tree:
 * {@code VBV/test/run-vbv-core-tests.sh}.
 */
public final class PerfCoreTests {
    private static int checks;
    private static int failures;

    private PerfCoreTests() {}

    public static void main(String[] args) {
        frames();
        summaries();
        heap();
        memoryPolicy();
        configText();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    private static float[] ring(float... values) {
        float[] data = new float[Math.max(64, values.length)];
        System.arraycopy(values, 0, data, 0, values.length);
        return data;
    }

    private static float[] repeat(float ms, int count) {
        float[] values = new float[count];
        java.util.Arrays.fill(values, ms);
        return values;
    }

    static void frames() {
        float[] sixty = repeat(1000.0F / 60.0F, 120);
        check(VBVFrameBudget.displayFps(sixty, 120, 120) == 60, "60 Hz frames report a 60 Hz display");
        float[] oneTwenty = repeat(1000.0F / 120.0F, 120);
        check(VBVFrameBudget.displayFps(oneTwenty, 120, 120) == 120, "120 Hz frames report a 120 Hz display");
        float[] fast = repeat(5.0F, 120);
        int fastDisplay = VBVFrameBudget.displayFps(fast, 120, 120);
        check(fastDisplay >= 144 && fastDisplay <= 165, "very fast frames snap to a real refresh rate, not 200: " + fastDisplay);
        float[] slow = repeat(33.3F, 120);
        check(VBVFrameBudget.displayFps(slow, 120, 120) == 60, "a slow machine still reports at least 60, never 30");
        check(VBVFrameBudget.displayFps(sixty, 10, 10) == 60, "too few frames fall back to 60");
        check(VBVFrameBudget.displayFps(null, 0, 0) == 60, "no frames fall back to 60");

        // A 60 Hz session with one hitch per 20 frames is not smooth.
        float[] hitchy = new float[120];
        for (int i = 0; i < hitchy.length; i++) hitchy[i] = (i % 20 == 0) ? 100.0F : 16.6F;
        VBVFrameBudget.Summary summary = VBVFrameBudget.of(hitchy, 120, 120);
        check(summary.goalFps() == 60 && summary.verdict() == VBVFrameBudget.Verdict.POOR,
            "a 95th percentile over budget is poor: " + summary);
        check(summary.advice().contains("render distance"), "poor advice names the first thing to lower: " + summary.advice());

        VBVFrameBudget.Summary empty = VBVFrameBudget.of(new float[64], 0, 0);
        check(empty.verdict() == VBVFrameBudget.Verdict.POOR && empty.advice().contains("No frames"),
            "no frames is reported plainly");
    }

    static void summaries() {
        float[] smooth = repeat(1000.0F / 60.0F, 120);
        VBVFrameBudget.Summary sixty = VBVFrameBudget.of(smooth, 120, 120);
        check(sixty.fps() >= 58 && sixty.fps() <= 61, "60 Hz samples read as about 60 FPS: " + sixty.fps());
        check(sixty.verdict() == VBVFrameBudget.Verdict.SMOOTH && sixty.hittingTarget(), "steady 60 is smooth");
        check(sixty.goalFps() == 60 && sixty.displayFps() == 60, "the goal and the measured display are both 60");
        check(sixty.p50Ms() == 17 || sixty.p50Ms() == 16, "the median is ~17 ms (rounded): " + sixty.p50Ms());

        // A 120 Hz panel rendering a good 60 FPS is meeting the client's goal, not failing its refresh.
        float[] highRefresh = new float[120];
        for (int i = 0; i < highRefresh.length; i++) highRefresh[i] = i >= 108 ? 8.3F : 16.7F;
        VBVFrameBudget.Summary capped = VBVFrameBudget.of(highRefresh, 120, 120);
        check(capped.displayFps() == 120 && capped.goalFps() == 60, "a 120 Hz display keeps a 60 FPS goal: " + capped);
        check(capped.verdict() == VBVFrameBudget.Verdict.SMOOTH, "60 FPS on a 120 Hz screen is smooth against the goal");

        float[] marginal = repeat(20.0F, 120); // 50 FPS against a 60 target
        VBVFrameBudget.Summary fifty = VBVFrameBudget.of(marginal, 120, 120);
        check(fifty.verdict() == VBVFrameBudget.Verdict.MARGINAL || fifty.verdict() == VBVFrameBudget.Verdict.POOR,
            "50 FPS is not smooth: " + fifty.verdict());
        check(fifty.fps() == 50, "the average is 50: " + fifty.fps());

        // A ring that has wrapped: only the newest count frames are read, not the old ones at a low index.
        float[] ring = repeat(1000.0F / 60.0F, 64);
        for (int i = 60; i < 64; i++) ring[i] = 100.0F;
        VBVFrameBudget.Summary wrapped = VBVFrameBudget.of(ring, 60, 60);
        check(wrapped.verdict() == VBVFrameBudget.Verdict.SMOOTH,
            "the newest frames are read after the ring wraps: " + wrapped);
    }

    static void heap() {
        check(VBVHeapPlan.estimateMb(20, 4, 0) > VBVHeapPlan.estimateMb(10, 4, 0), "more distance costs more");
        check(VBVHeapPlan.estimateMb(20, 4, 0) > VBVHeapPlan.estimateMb(20, 2, 0), "more mipmaps cost more");
        check(VBVHeapPlan.estimateMb(20, 4, 1000) > VBVHeapPlan.estimateMb(20, 4, 0), "LOD chunks cost something");

        check(VBVHeapPlan.maxRenderDistance(2048, 4, 0) >= 20, "2 GB fits the 20-chunk profile");
        int small = VBVHeapPlan.maxRenderDistance(256, 4, 0);
        check(small >= 2 && small <= 6, "256 MB allows only a tiny view: " + small);
        check(VBVHeapPlan.maxRenderDistance(2048, 4, 0) >= VBVHeapPlan.maxRenderDistance(512, 4, 0),
            "a bigger heap never suggests less distance");

        VBVHeapPlan.Estimate roomy = VBVHeapPlan.plan(2048, 20, 4, 0);
        check(roomy.fits() && roomy.usedMb() > 300 && roomy.usedMb() < 500, "the 20-chunk estimate is plausible: " + roomy.usedMb());
        check(roomy.suggestedDistance() >= 20 && roomy.advice().contains("Comfortable"), "2 GB at 20 chunks is comfortable");

        VBVHeapPlan.Estimate tight = VBVHeapPlan.plan(256, 20, 4, 0);
        check(!tight.fits(), "20 chunks in 256 MB does not fit");
        check(tight.suggestedDistance() <= 6 && !tight.advice().isEmpty(), "the plan suggests a tiny view: " + tight.advice());
        check(tight.freeMb() < 0, "a configuration that does not fit reports negative headroom");

        VBVHeapPlan.Estimate unknown = VBVHeapPlan.plan(0, 12, 2, 10);
        check(unknown.fits() && unknown.usedMb() > 0 && unknown.advice().contains("does not report"),
            "an unreported heap cap is not treated as zero");
        check(VBVHeapPlan.report(0, 12, 2, 10).contains("Heap fit"), "the report has a heap-fit line");
        check(VBVHeapPlan.report(2048, 20, 4, 0).contains("fits"), "the report says when it fits");
    }

    static void memoryPolicy() {
        check(VBVMemoryPolicy.underPressure(0.79F, 900, true), "79% of the cap is pressure");
        check(!VBVMemoryPolicy.underPressure(0.50F, 900, true), "half a heap with room is not pressure");
        check(VBVMemoryPolicy.underPressure(0.50F, 200, true), "less than 256 MB free is pressure even at 50%");
        check(VBVMemoryPolicy.critical(0.91F, 900, true), "91% of the cap is critical");
        check(!VBVMemoryPolicy.critical(0.85F, 900, true), "85% is pressure, not critical");
        check(VBVMemoryPolicy.critical(0.50F, 100, true), "less than 128 MB free is critical even at 50%");
        check(!VBVMemoryPolicy.critical(0.99F, 0, false), "an unreported heap cap is never critical");
        check(!VBVMemoryPolicy.underPressure(0.99F, 0, false), "an unreported heap cap is never pressure");
        check(VBVMemoryPolicy.reducedDistance(8, 1) == 7, "the first trim drops one chunk");
        check(VBVMemoryPolicy.reducedDistance(8, 2) == 6, "a later trim drops two chunks");
        check(VBVMemoryPolicy.reducedDistance(2, 9) == 2, "the trim never goes below two chunks");
        check(VBVMemoryPolicy.effectiveLimitMb(4096, false) == 2048, "a 4 GB report is capped at the 2 GB tab budget");
        check(VBVMemoryPolicy.effectiveLimitMb(4096, true) == 1664, "singleplayer reserves 384 MB for the server worker");
        check(VBVMemoryPolicy.effectiveLimitMb(1536, false) == 1536, "a 1.5 GB report is used as-is");
        check(VBVMemoryPolicy.effectiveLimitMb(1536, true) == 1152, "the worker reserve also applies below 2 GB");
        check(VBVMemoryPolicy.effectiveLimitMb(0, false) == 0, "no reported cap has no budget");
        check(VBVMemoryPolicy.effectiveLimitMb(300, true) == 256, "a tiny report never falls below the minimum budget");
    }

    static void configText() {
        check("a\nb".equals(VBVConfigText.decode(VBVConfigText.encode("a\nb"))),
            "a multi-line config value survives a save/load");
        check("back\\slash".equals(VBVConfigText.decode(VBVConfigText.encode("back\\slash"))),
            "a backslash in a config value survives a save/load");
        check("plain".equals(VBVConfigText.encode("plain")), "a plain config value is written unchanged");
        check("a\\nb".equals(VBVConfigText.encode("a\nb")), "a newline is escaped onto one line");
        check("a\nb".equals(VBVConfigText.decode("a\\nb")), "an escaped newline decodes back");
        check("x\\qy".equals(VBVConfigText.decode("x\\qy")), "an unknown escape is preserved, not dropped");
        check("a\nb\nc".equals(VBVConfigText.decode(VBVConfigText.encode("a\nb\nc"))),
            "the Modrinth installed list keeps every project id");
    }
}
