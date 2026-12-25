package com.melonman106.vbvclient.via;

/**
 * Every Java Edition release from 1.8 to 26.4.1 and the protocol it speaks.
 *
 * <p>The numbers come from the game files: the client jars linked on mcversions.net
 * carry a version.json with "protocol_version" since 1.14. The 1.8 to 1.13.2 jars have
 * no version.json; those numbers are the long-published values, the same ones ViaVersion
 * lists. Refresh this table with {@code VBV/tools/mc-release-protocols.py --write}.
 *
 * <p>One protocol can serve several releases ("1.20.3-1.20.4"). Rows are newest first
 * and line up one to one with ViaVersion's releases.
 */
public final class VBVReleases {

    /** "protocol|release,release,..." for each protocol, newest first (77 releases, 52 protocols). */
    private static final String[] ROWS = {
        "779|26.4.1",
        "778|26.4",
        "777|26.3",
        "776|26.2",
        "775|26.1,26.1.1,26.1.2",
        "774|1.21.11",
        "773|1.21.9,1.21.10",
        "772|1.21.7,1.21.8",
        "771|1.21.6",
        "770|1.21.5",
        "769|1.21.4",
        "768|1.21.2,1.21.3",
        "767|1.21,1.21.1",
        "766|1.20.5,1.20.6",
        "765|1.20.3,1.20.4",
        "764|1.20.2",
        "763|1.20,1.20.1",
        "762|1.19.4",
        "761|1.19.3",
        "760|1.19.1,1.19.2",
        "759|1.19",
        "758|1.18.2",
        "757|1.18,1.18.1",
        "756|1.17.1",
        "755|1.17",
        "754|1.16.4,1.16.5",
        "753|1.16.3",
        "751|1.16.2",
        "736|1.16.1",
        "735|1.16",
        "578|1.15.2",
        "575|1.15.1",
        "573|1.15",
        "498|1.14.4",
        "490|1.14.3",
        "485|1.14.2",
        "480|1.14.1",
        "477|1.14",
        "404|1.13.2",
        "401|1.13.1",
        "393|1.13",
        "340|1.12.2",
        "338|1.12.1",
        "335|1.12",
        "316|1.11.1,1.11.2",
        "315|1.11",
        "210|1.10,1.10.1,1.10.2",
        "110|1.9.3,1.9.4",
        "109|1.9.2",
        "108|1.9.1",
        "107|1.9",
        "47|1.8,1.8.1,1.8.2,1.8.3,1.8.4,1.8.5,1.8.6,1.8.7,1.8.8,1.8.9"
    };

    private static final int[] PROTOCOLS = new int[ROWS.length];
    private static final String[] LABELS = new String[ROWS.length];
    private static final String[][] NAMES = new String[ROWS.length][];

    static {
        for (int i = 0; i < ROWS.length; i++) {
            int bar = ROWS[i].indexOf('|');
            PROTOCOLS[i] = Integer.parseInt(ROWS[i].substring(0, bar));
            NAMES[i] = ROWS[i].substring(bar + 1).split(",");
            LABELS[i] = NAMES[i].length == 1
                    ? NAMES[i][0]
                    : NAMES[i][0] + "-" + NAMES[i][NAMES[i].length - 1];
        }
    }

    private VBVReleases() {}

    /** The releases that speak {@code protocol}: "26.4.1" or "1.20.3-1.20.4"; null if none is listed. */
    public static String label(int protocol) {
        for (int i = 0; i < PROTOCOLS.length; i++) {
            if (PROTOCOLS[i] == protocol) {
                return LABELS[i];
            }
        }
        return null;
    }

    /** The protocol of release {@code name} ("1.8.8", "26.1.2"), or -1 if no release has that name. */
    public static int protocol(String name) {
        if (name == null) {
            return -1;
        }
        String wanted = name.trim();
        for (int i = 0; i < NAMES.length; i++) {
            for (String release : NAMES[i]) {
                if (release.equals(wanted)) {
                    return PROTOCOLS[i];
                }
            }
        }
        return -1;
    }

    /** The highest protocol of a release whose name starts with {@code prefix} ("1.21."), or -1. */
    public static int newest(String prefix) {
        if (prefix == null || prefix.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < NAMES.length; i++) {
            for (String release : NAMES[i]) {
                if (release.startsWith(prefix)) {
                    return PROTOCOLS[i];
                }
            }
        }
        return -1;
    }
}
