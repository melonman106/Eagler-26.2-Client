package com.eaglercraft.patcher;

import java.util.ArrayList;
import java.util.List;

/** Fixture-free checks for the 26.3 profile and measured-baseline policy. */
public final class JarProfileTest {
    private static final String MC_26_2_JSON =
            "{\"id\":\"26.2\",\"world_version\":4903,\"protocol_version\":776,\"java_version\":25}";
    private static final String MC_26_3_JSON =
            "{\"id\":\"26.3\",\"world_version\":5023,\"protocol_version\":777,\"java_version\":25}";

    private JarProfileTest() {
    }

    public static void main(String[] args) {
        expect(JarProfile.identify(MC_26_2_JSON) == JarProfile.MC_26_2, "26.2 metadata");
        expect(JarProfile.identify(MC_26_3_JSON) == JarProfile.MC_26_3, "26.3 metadata");
        expect(JarProfile.MC_26_2.acceptsPatchBundle(), "26.2 accepts a patch bundle");
        expect(!JarProfile.MC_26_3.acceptsPatchBundle(), "26.3 does not accept the 26.2 bundle");
        expect(JarProfile.MC_26_2.hasPinnedBaseline(), "26.2 baseline is pinned");
        expect(!JarProfile.MC_26_3.hasPinnedBaseline(), "26.3 baseline is measured");
        expect(JarProfile.MC_26_2.decompilerHeapCapMiB() == 4096, "26.2 heap cap");
        expect(JarProfile.MC_26_3.decompilerHeapCapMiB() == 8192, "26.3 heap cap");

        expect(JarProfile.matchSha256(41_483_720L, JarProfile.MC_26_3.sha256()) == JarProfile.MC_26_3,
                "26.3 SHA-256 match");
        expect(JarProfile.matchSha256(1L, JarProfile.MC_26_3.sha256()) == null, "26.3 size mismatch");
        expect(JarProfile.matchHash(41_483_720L, JarProfile.MC_26_3.sha256(),
                JarProfile.MC_26_3.sha256()) == null, "SHA-1 must also match");

        reject(() -> JarProfile.identify("{\"id\":\"26.4\",\"world_version\":5100,"
                + "\"protocol_version\":778,\"java_version\":25}"), "unsupported version");
        reject(() -> JarProfile.identify("{\"id\":\"26.3\",\"world_version\":4903,"
                + "\"protocol_version\":777,\"java_version\":25}"), "wrong world_version");
        reject(() -> JarProfile.identify("{\"id\":\"26.3\",\"world_version\":5023,"
                + "\"protocol_version\":776,\"java_version\":25}"), "wrong protocol_version");
        reject(() -> JarProfile.identify("{\"id\":\"26.3\",\"world_version\":5023,"
                + "\"protocol_version\":777,\"java_version\":17}"), "wrong java_version");

        List<Main.FileRecord> records = new ArrayList<>();
        records.add(new Main.FileRecord("net/minecraft/Example.java", "00".repeat(32), 10));
        records.add(new Main.FileRecord("net/minecraft/Other.java", "11".repeat(32), 20));
        String digest = Main.manifestDigest(records);

        Main.assertBaselineSourceIdentity(records, JarProfile.MC_26_3, 2, digest);
        Main.assertBaselineSourceIdentity(records, JarProfile.MC_26_3, -1, null);
        reject(() -> Main.assertBaselineSourceIdentity(records, JarProfile.MC_26_3, 1, digest),
                "baseline count mismatch");
        reject(() -> Main.assertBaselineSourceIdentity(records, JarProfile.MC_26_3, 2, "22".repeat(32)),
                "baseline digest mismatch");
        reject(() -> Main.assertBaselineSourceIdentity(List.of(), JarProfile.MC_26_2, -1, null),
                "26.2 pinned baseline still rejects an empty tree");

        System.out.println("JarProfile/26.3 baseline contracts: PASS");
    }

    private static void expect(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError("failed: " + label);
        }
    }

    private static void reject(Runnable action, String label) {
        try {
            action.run();
        } catch (RuntimeException expected) {
            return;
        }
        throw new AssertionError("accepted unexpectedly: " + label);
    }
}
