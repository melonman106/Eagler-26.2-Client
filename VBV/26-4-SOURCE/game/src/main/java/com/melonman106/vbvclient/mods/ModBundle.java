package com.melonman106.vbvclient.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A mod pack: a named list of mods with the SHA-256 and size of each file, optionally with an HTTPS download for each.
 *
 * <p>Two shapes carry the same data. A {@code .vbvpack} file is ordinary JSON and can be attached anywhere; a
 * {@code vbvmods:...} link is the same JSON, UTF-8 and Base64url encoded, so a pack fits in a chat message. The link
 * only carries metadata (id, name, version, hash, size, URL); the mods themselves are still downloaded and checked one
 * by one, and only when the player asks for them. Nothing here installs or runs anything.</p>
 *
 * <p>A pack whose members all have an HTTPS download is {@link Bundle#installable()}; one without URLs is still useful
 * as an inventory: it says which versions and exact files a server, video or friend is using, and
 * {@link #match(Bundle, Map, Map)} tells the player what differs from what they have.</p>
 *
 * <p>No game classes are used here, so a plain-JVM test can build, encode, read and compare packs.</p>
 */
public final class ModBundle {
    public static final int FORMAT = 1;
    public static final String PREFIX = "vbvmods:";
    /** Most mods one pack may list. */
    public static final int MAX_MEMBERS = 64;
    /** Same per-mod limit as an imported zip. */
    public static final long MAX_SIZE = 24L * 1024L * 1024L;
    /** All members together; the same budget as one import batch. */
    public static final long MAX_TOTAL = 96L * 1024L * 1024L;
    /** Longest link that is still comfortable to paste into a chat message. */
    public static final int MAX_LINK = 12_000;

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Set<String> KNOWN = Set.of("format", "name", "description", "mods");
    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();

    private ModBundle() {}

    /** One mod in a pack. {@code url} is empty when the pack only describes the file. */
    public record Member(String id, String name, String version, String sha256, long size, String url) {
        public boolean fetchable() {
            return url != null && url.startsWith("https://");
        }
    }

    /** A parsed or built pack. {@code problems} empty means it can be used. */
    public record Bundle(String name, String description, List<Member> members, List<String> problems, List<String> warnings) {
        public boolean ok() {
            return problems.isEmpty();
        }

        /** True when every member can be downloaded by the client. */
        public boolean installable() {
            for (Member member : members) if (!member.fetchable()) return false;
            return !members.isEmpty();
        }

        public long totalBytes() {
            long total = 0L;
            for (Member member : members) total += member.size();
            return total;
        }
    }

    /** What the client has compared with one member. */
    public enum State {
        /** The same id, version and file hash is installed. */
        PRESENT,
        /** Installed, but at another version. */
        DIFFERENT_VERSION,
        /** Installed at the same version, but the file is not byte-identical. */
        DIFFERENT_FILE,
        /** Not installed. */
        MISSING
    }

    public record Match(Member member, State state, String heldVersion) {
        public boolean needsDownload() {
            return state != State.PRESENT;
        }
    }

    /** Reads a {@code .vbvpack} JSON document. */
    public static Bundle parse(String json) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<Member> members = new ArrayList<>();
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json == null ? "" : json);
            if (!parsed.isJsonObject()) return failed("A pack must be a JSON object ({ ... }).");
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            return failed("This is not valid JSON.");
        }
        for (String key : root.keySet()) {
            if (!KNOWN.contains(key)) warnings.add("Unknown pack field \"" + key + "\" is ignored.");
        }
        int format = root.has("format") && root.get("format").isJsonPrimitive() && root.get("format").getAsJsonPrimitive().isNumber()
            ? root.get("format").getAsInt() : 0;
        if (format != FORMAT) problems.add("The pack uses format " + format + "; this client reads format " + FORMAT + ".");
        String name = text(root.get("name"), 64);
        if (name.isEmpty()) name = "Mod pack";
        String description = text(root.get("description"), 240);
        JsonElement list = root.get("mods");
        if (list == null || !list.isJsonArray()) {
            problems.add("The pack has no \"mods\" list.");
            return new Bundle(name, description, List.of(), List.copyOf(problems), List.copyOf(warnings));
        }
        JsonArray array = list.getAsJsonArray();
        if (array.size() > MAX_MEMBERS) {
            problems.add("The pack lists " + array.size() + " mods; at most " + MAX_MEMBERS + " are accepted.");
        }
        Set<String> seen = new HashSet<>();
        long total = 0L;
        for (int i = 0; i < array.size() && i < MAX_MEMBERS; i++) {
            String where = "mods[" + i + "]";
            JsonElement element = array.get(i);
            if (!element.isJsonObject()) {
                problems.add(where + " is not an object.");
                continue;
            }
            JsonObject object = element.getAsJsonObject();
            String rawId = raw(object.get("id"));
            String id = rawId.toLowerCase(Locale.ROOT);
            if (rawId.isEmpty() || rawId.length() > 64 || !ModManifest.ID.matcher(id).matches()) {
                problems.add(where + ": \"" + rawId + "\" is not a valid mod id (2-64 characters, starting with a letter).");
                continue;
            }
            if (!seen.add(id)) {
                problems.add(where + ": the id \"" + id + "\" appears twice.");
                continue;
            }
            String version = raw(object.get("version"));
            if (version.isEmpty() || version.length() > 40) {
                problems.add(where + " (" + id + "): \"version\" is required and must be at most 40 characters.");
                continue;
            }
            String hash = raw(object.get("sha256")).toLowerCase(Locale.ROOT);
            if (!SHA256.matcher(hash).matches()) {
                problems.add(where + " (" + id + "): \"sha256\" must be exactly 64 hex characters.");
                continue;
            }
            long size = number(object.get("size"));
            if (size < 1L || size > MAX_SIZE) {
                problems.add(where + " (" + id + "): \"size\" must be between 1 and " + MAX_SIZE + " bytes.");
                continue;
            }
            String url = raw(object.get("url"));
            if (url.length() > 400 || (!url.isEmpty() && !safeUrl(url))) {
                problems.add(where + " (" + id + "): \"url\" must be an https:// address of at most 400 characters, without spaces.");
                continue;
            }
            String display = raw(object.get("name"));
            if (display.length() > 64) {
                problems.add(where + " (" + id + "): \"name\" must be at most 64 characters.");
                continue;
            }
            if (display.isEmpty()) display = id;
            total += size;
            members.add(new Member(id, display, version, hash, size, url));
        }
        if (total > MAX_TOTAL) {
            problems.add("The pack's mods add up to " + total + " bytes; at most " + MAX_TOTAL + " are accepted.");
        }
        Bundle bundle = new Bundle(name, description, List.copyOf(members), List.copyOf(problems), List.copyOf(warnings));
        if (bundle.ok() && bundle.members().isEmpty()) problems.add("The pack has no usable mods.");
        if (bundle.ok() && link(bundle) == null) {
            warnings.add("This pack is too large for a vbvmods: link; share the .vbvpack file instead.");
        }
        return new Bundle(bundle.name(), bundle.description(), bundle.members(), List.copyOf(problems), List.copyOf(warnings));
    }

    /** Builds a pack from members, checking the same rules as {@link #parse(String)}. */
    public static Bundle create(String name, String description, List<Member> members) {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        root.addProperty("name", text(name, 64).isEmpty() ? "Mod pack" : text(name, 64));
        if (!text(description, 240).isEmpty()) root.addProperty("description", text(description, 240));
        JsonArray array = new JsonArray();
        for (Member member : members) {
            JsonObject object = new JsonObject();
            object.addProperty("id", member.id());
            object.addProperty("name", member.name());
            object.addProperty("version", member.version());
            object.addProperty("sha256", member.sha256());
            object.addProperty("size", member.size());
            if (member.url() != null && !member.url().isEmpty()) object.addProperty("url", member.url());
            array.add(object);
        }
        root.add("mods", array);
        return parse(root.toString());
    }

    /** The pack as a {@code .vbvpack} document. */
    public static String toJson(Bundle bundle) {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        root.addProperty("name", bundle.name());
        if (!bundle.description().isEmpty()) root.addProperty("description", bundle.description());
        JsonArray array = new JsonArray();
        for (Member member : bundle.members()) {
            JsonObject object = new JsonObject();
            object.addProperty("id", member.id());
            object.addProperty("name", member.name());
            object.addProperty("version", member.version());
            object.addProperty("sha256", member.sha256());
            object.addProperty("size", member.size());
            if (member.url() != null && !member.url().isEmpty()) object.addProperty("url", member.url());
            array.add(object);
        }
        root.add("mods", array);
        return root.toString();
    }

    /** The pack as a link, or null when it would be longer than {@link #MAX_LINK}. */
    public static String link(Bundle bundle) {
        // Never hand out a link the client would refuse to read back.
        if (bundle == null || !bundle.ok()) return null;
        String encoded = encode(("" + toJson(bundle)).getBytes(StandardCharsets.UTF_8));
        if (encoded == null || PREFIX.length() + encoded.length() > MAX_LINK) return null;
        return PREFIX + encoded;
    }

    /** Reads a {@code vbvmods:} link. */
    public static Bundle fromLink(String link) {
        if (link == null) return failed("No link was given.");
        String trimmed = link.trim();
        if (!trimmed.startsWith(PREFIX)) return failed("A pack link starts with " + PREFIX + ".");
        String encoded = trimmed.substring(PREFIX.length()).replaceAll("\\s", "");
        byte[] bytes = decode(encoded);
        if (bytes == null) return failed("The pack link is damaged (not valid Base64url).");
        if (bytes.length > 24_000) return failed("The pack link is too long.");
        return parse(new String(bytes, StandardCharsets.UTF_8));
    }

    /**
     * Compares a pack with what is installed.
     *
     * @param heldHashes   installed mod id to the SHA-256 of its zip, lower case
     * @param heldVersions installed mod id to its version, used to tell an old version from a different file
     */
    public static List<Match> match(Bundle bundle, Map<String, String> heldHashes, Map<String, String> heldVersions) {
        List<Match> out = new ArrayList<>();
        if (bundle == null) return out;
        for (Member member : bundle.members()) {
            String held = heldHashes == null ? null : heldHashes.get(member.id());
            String version = heldVersions == null ? null : heldVersions.get(member.id());
            if (held == null) out.add(new Match(member, State.MISSING, ""));
            else if (held.equalsIgnoreCase(member.sha256())) out.add(new Match(member, State.PRESENT, version == null ? member.version() : version));
            else if (version != null && !version.isEmpty() && !version.equals(member.version())) {
                out.add(new Match(member, State.DIFFERENT_VERSION, version));
            } else out.add(new Match(member, State.DIFFERENT_FILE, version == null ? "" : version));
        }
        return out;
    }

    /** A short plain-text summary for the checker and the details screen. */
    public static String text(Bundle bundle) {
        StringBuilder out = new StringBuilder();
        out.append(bundle.name());
        out.append(" - ").append(bundle.members().size()).append(bundle.members().size() == 1 ? " mod" : " mods");
        if (bundle.totalBytes() > 0) out.append(", ").append(kb(bundle.totalBytes()));
        out.append(bundle.installable() ? ", all downloadable" : ", some files have no download");
        out.append('\n');
        for (Member member : bundle.members()) {
            out.append("  ").append(member.id()).append(' ').append(member.version())
                .append(" (").append(kb(member.size())).append(member.fetchable() ? ", HTTPS" : ", no URL").append(")\n");
        }
        return out.toString();
    }

    // ---- SHA-256 ----

    private static final int[] K = {
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
    };

    /**
     * SHA-256 of a byte array, lower-case hex. Implemented here rather than through {@link java.security.MessageDigest}
     * so the same code runs in the browser build, the CLI and the tests.
     */
    public static String sha256(byte[] data) {
        int[] h = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
        int length = data == null ? 0 : data.length;
        long bits = (long) length * 8L;
        int padded = ((length + 8) / 64 + 1) * 64;
        byte[] block = new byte[padded];
        if (length > 0) System.arraycopy(data, 0, block, 0, length);
        block[length] = (byte) 0x80;
        for (int i = 0; i < 8; i++) block[padded - 1 - i] = (byte) (bits >>> (8 * i));
        int[] w = new int[64];
        for (int offset = 0; offset < padded; offset += 64) {
            for (int i = 0; i < 16; i++) {
                int at = offset + i * 4;
                w[i] = ((block[at] & 0xFF) << 24) | ((block[at + 1] & 0xFF) << 16)
                    | ((block[at + 2] & 0xFF) << 8) | (block[at + 3] & 0xFF);
            }
            for (int i = 16; i < 64; i++) {
                int s0 = Integer.rotateRight(w[i - 15], 7) ^ Integer.rotateRight(w[i - 15], 18) ^ (w[i - 15] >>> 3);
                int s1 = Integer.rotateRight(w[i - 2], 17) ^ Integer.rotateRight(w[i - 2], 19) ^ (w[i - 2] >>> 10);
                w[i] = w[i - 16] + s0 + w[i - 7] + s1;
            }
            int a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], hh = h[7];
            for (int i = 0; i < 64; i++) {
                int s1 = Integer.rotateRight(e, 6) ^ Integer.rotateRight(e, 11) ^ Integer.rotateRight(e, 25);
                int ch = (e & f) ^ (~e & g);
                int t1 = hh + s1 + ch + K[i] + w[i];
                int s0 = Integer.rotateRight(a, 2) ^ Integer.rotateRight(a, 13) ^ Integer.rotateRight(a, 22);
                int maj = (a & b) ^ (a & c) ^ (b & c);
                int t2 = s0 + maj;
                hh = g;
                g = f;
                f = e;
                e = d + t1;
                d = c;
                c = b;
                b = a;
                a = t1 + t2;
            }
            h[0] += a; h[1] += b; h[2] += c; h[3] += d;
            h[4] += e; h[5] += f; h[6] += g; h[7] += hh;
        }
        StringBuilder out = new StringBuilder(64);
        for (int value : h) {
            for (int shift = 28; shift >= 0; shift -= 4) out.append(Character.forDigit((value >>> shift) & 0xF, 16));
        }
        return out.toString();
    }

    // ---- helpers ----

    private static Bundle failed(String problem) {
        return new Bundle("Mod pack", "", List.of(), List.of(problem), List.of());
    }

    private static boolean safeUrl(String url) {
        if (!url.startsWith("https://") || url.length() > 400 || url.indexOf(' ') >= 0 || url.indexOf('\\') >= 0) return false;
        String rest = url.substring("https://".length());
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        return !host.isEmpty() && host.indexOf('@') < 0;
    }

    /** A field exactly as written, trimmed but never shortened: truncating a hash or an id would change its meaning. */
    private static String raw(JsonElement element) {
        return element == null || element.isJsonNull() || !element.isJsonPrimitive() ? "" : element.getAsString().trim();
    }

    private static String text(JsonElement element, int max) {
        return text(element == null || element.isJsonNull() || !element.isJsonPrimitive() ? "" : element.getAsString(), max);
    }

    private static String text(String value, int max) {
        String text = value == null ? "" : value.trim();
        return text.length() > max ? text.substring(0, max) : text;
    }

    private static long number(JsonElement element) {
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return 0L;
        return element.getAsLong();
    }

    private static String kb(long bytes) {
        return bytes < 1024L ? bytes + " B" : (bytes < 1024L * 1024L ? (bytes / 1024L) + " KB" : (bytes / (1024L * 1024L)) + " MB");
    }

    private static String encode(byte[] data) {
        StringBuilder out = new StringBuilder((data.length * 4 + 2) / 3);
        for (int i = 0; i < data.length; i += 3) {
            int b0 = data[i] & 0xFF;
            int b1 = i + 1 < data.length ? data[i + 1] & 0xFF : 0;
            int b2 = i + 2 < data.length ? data[i + 2] & 0xFF : 0;
            out.append(B64[b0 >>> 2]);
            out.append(B64[((b0 & 0x03) << 4) | (b1 >>> 4)]);
            if (i + 1 < data.length) out.append(B64[((b1 & 0x0F) << 2) | (b2 >>> 6)]);
            if (i + 2 < data.length) out.append(B64[b2 & 0x3F]);
        }
        return out.toString();
    }

    private static byte[] decode(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (index(c) < 0) return null;
        }
        int length = text.length();
        if (length % 4 == 1) return null;
        byte[] out = new byte[length * 3 / 4];
        int at = 0;
        for (int i = 0; i < length; i += 4) {
            int c0 = index(text.charAt(i));
            int c1 = i + 1 < length ? index(text.charAt(i + 1)) : 0;
            int c2 = i + 2 < length ? index(text.charAt(i + 2)) : 0;
            int c3 = i + 3 < length ? index(text.charAt(i + 3)) : 0;
            if (c0 < 0 || c1 < 0 || c2 < 0 || c3 < 0) return null;
            int bits = (c0 << 18) | (c1 << 12) | (c2 << 6) | c3;
            if (at < out.length) out[at++] = (byte) (bits >>> 16);
            if (i + 2 < length && at < out.length) out[at++] = (byte) (bits >>> 8);
            if (i + 3 < length && at < out.length) out[at++] = (byte) bits;
        }
        if (at != out.length) {
            byte[] shorter = new byte[at];
            System.arraycopy(out, 0, shorter, 0, at);
            return shorter;
        }
        return out;
    }

    private static int index(char c) {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return 26 + (c - 'a');
        if (c >= '0' && c <= '9') return 52 + (c - '0');
        if (c == '-') return 62;
        if (c == '_') return 63;
        return -1;
    }
}
