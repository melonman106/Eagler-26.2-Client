package com.eaglercraft.patcher;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Identity of an official Minecraft client JAR accepted by the source patcher.
 *
 * <p>The 26.2 entry is the original pinned input of this tool. The 26.3 entry
 * was added so a regular Mojang 26.3 client JAR can be decompiled without the
 * 26.2 pins. 26.3 has no accepted source patch bundle, so a 26.3 run stops
 * after the decompile and records its measured baseline in the receipt (the
 * 2026-12-08 measurement is documented in PORT-26.3-STATUS.md). A later run can
 * verify that measurement with {@code --expected-baseline-file-count} and
 * {@code --expected-baseline-manifest-sha256}.</p>
 */
final class JarProfile {

    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern WORLD_VERSION = Pattern.compile("\"world_version\"\\s*:\\s*(\\d+)");
    private static final Pattern PROTOCOL_VERSION = Pattern.compile("\"protocol_version\"\\s*:\\s*(\\d+)");
    private static final Pattern JAVA_VERSION = Pattern.compile("\"java_version\"\\s*:\\s*(\\d+)");

    static final JarProfile MC_26_2 = new JarProfile(
            "26.2",
            39_193_383L,
            "2dc72797acbc1b63fc16a11c4ac393605f453754",
            "40896ee9f1e2bec3c934daac7e93d41e9e3d9c2f8ae0ca366d52ffbfd1afa290",
            4903,
            776,
            25,
            7_055,
            "747714ab16c5c0618c10096d9d243ac4d35356dde617603e97b19dd76acb882b",
            true);

    static final JarProfile MC_26_3 = new JarProfile(
            "26.3",
            41_483_720L,
            "e877b6a07acd633fb3bb475002175cec036e7b87",
            "4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d",
            5023,
            777,
            25,
            -1,
            null,
            false);

    private final String version;
    private final long size;
    private final String sha1;
    private final String sha256;
    private final int worldVersion;
    private final int protocolVersion;
    private final int javaVersion;
    private final int expectedJavaFiles;
    private final String expectedManifestSha256;
    private final boolean acceptedPatchBundle;

    private JarProfile(String version, long size, String sha1, String sha256, int worldVersion,
            int protocolVersion, int javaVersion, int expectedJavaFiles, String expectedManifestSha256,
            boolean acceptedPatchBundle) {
        this.version = version;
        this.size = size;
        this.sha1 = sha1;
        this.sha256 = sha256;
        this.worldVersion = worldVersion;
        this.protocolVersion = protocolVersion;
        this.javaVersion = javaVersion;
        this.expectedJavaFiles = expectedJavaFiles;
        this.expectedManifestSha256 = expectedManifestSha256;
        this.acceptedPatchBundle = acceptedPatchBundle;
    }

    String version() {
        return version;
    }

    String sha256() {
        return sha256;
    }

    int expectedJavaFiles() {
        return expectedJavaFiles;
    }

    String expectedManifestSha256() {
        return expectedManifestSha256;
    }

    boolean hasPinnedBaseline() {
        return expectedJavaFiles > 0 && expectedManifestSha256 != null;
    }

    boolean acceptsPatchBundle() {
        return acceptedPatchBundle;
    }

    /** 26.3 needs a larger decompiler heap than the original 26.2 workspace. */
    int decompilerHeapCapMiB() {
        return this == MC_26_3 ? 8192 : 4096;
    }

    String displayName() {
        return "Minecraft " + version;
    }

    private boolean matchesSizeAndSha256(long size, String sha256) {
        return this.size == size && this.sha256.equals(sha256);
    }

    /** Returns the profile whose exact JAR identity matches, or {@code null}. */
    static JarProfile matchHash(long size, String sha1, String sha256) {
        for (JarProfile profile : new JarProfile[] { MC_26_2, MC_26_3 }) {
            if (profile.matchesSizeAndSha256(size, sha256) && profile.sha1.equals(sha1)) {
                return profile;
            }
        }
        return null;
    }

    /** GUI-friendly identity check when only a SHA-256 digest is available. */
    static JarProfile matchSha256(long size, String sha256) {
        for (JarProfile profile : new JarProfile[] { MC_26_2, MC_26_3 }) {
            if (profile.matchesSizeAndSha256(size, sha256)) {
                return profile;
            }
        }
        return null;
    }

    void verify(long actualSize, String actualSha1, String actualSha256) {
        if (!matchesSizeAndSha256(actualSize, actualSha256) || !sha1.equals(actualSha1)) {
            throw new ProfileError("client JAR is not the pinned " + displayName() + " input: size="
                    + actualSize + " sha1=" + actualSha1 + " sha256=" + actualSha256
                    + " (expected size=" + size + " sha1=" + sha1 + " sha256=" + sha256 + ")");
        }
    }

    static JarProfile identify(String json) {
        String id = requiredText(json, ID, "id");
        JarProfile profile;
        if ("26.2".equals(id)) {
            profile = MC_26_2;
        } else if ("26.3".equals(id)) {
            profile = MC_26_3;
        } else {
            throw new ProfileError("unsupported Minecraft client version \"" + id
                    + "\": this patcher accepts the official 26.2 and 26.3 client JARs");
        }
        int world = requiredInt(json, WORLD_VERSION, "world_version");
        int protocol = requiredInt(json, PROTOCOL_VERSION, "protocol_version");
        int java = requiredInt(json, JAVA_VERSION, "java_version");
        if (world != profile.worldVersion || protocol != profile.protocolVersion || java != profile.javaVersion) {
            throw new ProfileError("client version.json is not the pinned " + profile.displayName()
                    + " metadata: world_version=" + world + " protocol_version=" + protocol
                    + " java_version=" + java + " (expected " + profile.worldVersion + ", "
                    + profile.protocolVersion + ", " + profile.javaVersion + ")");
        }
        return profile;
    }

    private static String requiredText(String json, Pattern pattern, String field) {
        Matcher matcher = pattern.matcher(json);
        if (!matcher.find()) {
            throw new ProfileError("client version.json has no " + field);
        }
        return matcher.group(1);
    }

    private static int requiredInt(String json, Pattern pattern, String field) {
        Matcher matcher = pattern.matcher(json);
        if (!matcher.find()) {
            throw new ProfileError("client version.json has no numeric " + field);
        }
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException ex) {
            throw new ProfileError("client version.json has an invalid " + field);
        }
    }

    /** A rejected client identity or version metadata value. */
    static final class ProfileError extends RuntimeException {
        private static final long serialVersionUID = 1L;

        ProfileError(String message) {
            super(message);
        }
    }
}
