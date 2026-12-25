#!/usr/bin/env python3
"""Exact protocol number of every Java Edition release, read from the game files.

https://mcversions.net/download/<version> links the official client.jar (on
piston-data.mojang.com). The jar of 1.14 and newer holds a version.json with
"protocol_version"; the script reads only that small entry with HTTP range requests.
The 1.8 to 1.13.2 jars have no version.json, so those numbers come from the
long-published values in OLD_PROTOCOLS (the same ones ViaVersion lists).

The release list comes from Mojang's version manifest. Without arguments the script
checks VBVReleases.java against the releases the manifest lists today; --write
rewrites VBVReleases.java from the fetched data.
"""
from __future__ import annotations

import argparse
import json
import re
import struct
import sys
import urllib.request
import zlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
JAVA = REPO / "VBV/src-26.4/main/java/com/melonman106/vbvclient/via/VBVReleases.java"
MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
MCVERSIONS_URL = "https://mcversions.net/download/{}"

# 1.8 to 1.13.2: the jars do not carry version.json. These are the protocol numbers
# ViaVersion lists and every protocol table agrees on.
OLD_PROTOCOLS = {
    "1.8": 47, "1.8.1": 47, "1.8.2": 47, "1.8.3": 47, "1.8.4": 47,
    "1.8.5": 47, "1.8.6": 47, "1.8.7": 47, "1.8.8": 47, "1.8.9": 47,
    "1.9": 107, "1.9.1": 108, "1.9.2": 109, "1.9.3": 110, "1.9.4": 110,
    "1.10": 210, "1.10.1": 210, "1.10.2": 210,
    "1.11": 315, "1.11.1": 316, "1.11.2": 316,
    "1.12": 335, "1.12.1": 338, "1.12.2": 340,
    "1.13": 393, "1.13.1": 401, "1.13.2": 404,
}


def http(url, headers=None, timeout=60):
    request = urllib.request.Request(
        url, headers={"User-Agent": "vbv-release-protocols/1.0", **(headers or {})})
    return urllib.request.urlopen(request, timeout=timeout)


def version_key(name):
    return tuple(int(part) for part in name.split("."))


def _range(url, spec):
    response = http(url, {"Range": spec})
    if response.status != 206:
        raise RuntimeError(f"range request refused: {url}")
    return response.read(), response.headers.get("Content-Range", "")


def client_jar_url(version):
    """The client.jar link on the release's mcversions.net download page."""
    page = http(MCVERSIONS_URL.format(version)).read().decode("utf-8", "replace")
    links = re.findall(r'https://[^"\']+/client\.jar', page)
    return links[0] if links else None


def jar_protocol(jar_url):
    """Read protocol_version from version.json inside a remote client.jar."""
    tail, content_range = _range(jar_url, "bytes=-65536")
    if "/" not in content_range:
        raise RuntimeError(f"no Content-Range header: {jar_url}")
    end_of_central = tail.rfind(b"PK\x05\x06")
    if end_of_central < 0:
        raise RuntimeError(f"zip end record missing: {jar_url}")
    cd_size, cd_offset = struct.unpack_from("<II", tail, end_of_central + 12)
    if cd_offset == 0xFFFFFFFF or cd_size == 0xFFFFFFFF:
        zip64 = tail.rfind(b"PK\x06\x06")
        if zip64 < 0:
            raise RuntimeError(f"zip64 end record missing: {jar_url}")
        cd_size, cd_offset = struct.unpack_from("<QQ", tail, zip64 + 40)
    directory, _ = _range(jar_url, f"bytes={cd_offset}-{cd_offset + cd_size - 1}")

    position = 0
    while position + 46 <= len(directory) and directory[position:position + 4] == b"PK\x01\x02":
        fields = struct.unpack_from("<HHHHHHIIIHHHHHII", directory, position + 4)
        method = fields[3]
        compressed, uncompressed = fields[7], fields[8]
        name_len, extra_len, comment_len = fields[9], fields[10], fields[11]
        offset = fields[15]
        name = directory[position + 46:position + 46 + name_len].decode("utf-8", "replace")
        extra = directory[position + 46 + name_len:position + 46 + name_len + extra_len]
        if compressed == 0xFFFFFFFF or uncompressed == 0xFFFFFFFF or offset == 0xFFFFFFFF:
            cursor = 0
            while cursor + 4 <= len(extra):
                header_id, header_size = struct.unpack_from("<HH", extra, cursor)
                if header_id == 1:
                    values = extra[cursor + 4:cursor + 4 + header_size]
                    at = 0
                    if uncompressed == 0xFFFFFFFF:
                        uncompressed = struct.unpack_from("<Q", values, at)[0]
                        at += 8
                    if compressed == 0xFFFFFFFF:
                        compressed = struct.unpack_from("<Q", values, at)[0]
                        at += 8
                    if offset == 0xFFFFFFFF:
                        offset = struct.unpack_from("<Q", values, at)[0]
                        at += 8
                cursor += 4 + header_size
        if name == "version.json":
            local, _ = _range(jar_url, f"bytes={offset}-{offset + 30 + compressed + 4096}")
            if local[:4] != b"PK\x03\x04":
                raise RuntimeError(f"bad zip local header: {jar_url}")
            local_name, local_extra = struct.unpack_from("<HH", local, 26)
            start = 30 + local_name + local_extra
            data = local[start:start + compressed]
            if method == 8:
                data = zlib.decompress(data, -15)
            elif method != 0:
                raise RuntimeError(f"zip compression method {method}: {jar_url}")
            version = json.loads(data)
            return int(version.get("protocol_version", version.get("protocolVersion")))
        position += 46 + name_len + extra_len + comment_len
    return None


def release_protocol(version):
    if version in OLD_PROTOCOLS:
        return OLD_PROTOCOLS[version], "known"
    jar = client_jar_url(version)
    if not jar:
        raise RuntimeError(f"mcversions.net has no client.jar link for {version}")
    protocol = jar_protocol(jar)
    if protocol is None:
        raise RuntimeError(f"version.json not found in the client.jar of {version}")
    return protocol, "jar"


def fetch_rows():
    manifest = json.loads(http(MANIFEST_URL).read())
    releases = [entry["id"] for entry in manifest["versions"] if entry["type"] == "release"]
    if "1.8" not in releases:
        raise SystemExit("the Mojang version manifest has no 1.8 release")
    newest_first = releases[:releases.index("1.8") + 1]
    with ThreadPoolExecutor(max_workers=8) as pool:
        results = list(pool.map(release_protocol, newest_first))
    groups = {}
    for name, (protocol, source) in zip(newest_first, results):
        groups.setdefault(protocol, []).append(name)
        print(f"  {name:8s} {protocol:4d} ({'client jar version.json' if source == 'jar' else 'known 1.8-1.13 value'})")
    rows = []
    for protocol in sorted(groups, reverse=True):
        rows.append((protocol, sorted(groups[protocol], key=version_key)))
    return rows


def render_java(rows):
    first = rows[-1][1][0]
    last = rows[0][1][-1]
    count = sum(len(names) for _, names in rows)
    lines = [
        "package com.melonman106.vbvclient.via;",
        "",
        "/**",
        f" * Every Java Edition release from {first} to {last} and the protocol it speaks.",
        " *",
        " * <p>The numbers come from the game files: the client jars linked on mcversions.net",
        " * carry a version.json with \"protocol_version\" since 1.14. The 1.8 to 1.13.2 jars have",
        " * no version.json; those numbers are the long-published values, the same ones ViaVersion",
        " * lists. Refresh this table with {@code VBV/tools/mc-release-protocols.py --write}.",
        " *",
        " * <p>One protocol can serve several releases (\"1.20.3-1.20.4\"). Rows are newest first",
        " * and line up one to one with ViaVersion's releases.",
        " */",
        "public final class VBVReleases {",
        "",
        f"    /** \"protocol|release,release,...\" for each protocol, newest first ({count} releases, {len(rows)} protocols). */",
        "    private static final String[] ROWS = {",
    ]
    for index, (protocol, names) in enumerate(rows):
        comma = "," if index + 1 < len(rows) else ""
        lines.append(f"        \"{protocol}|{','.join(names)}\"{comma}")
    lines += [
        "    };",
        "",
        "    private static final int[] PROTOCOLS = new int[ROWS.length];",
        "    private static final String[] LABELS = new String[ROWS.length];",
        "    private static final String[][] NAMES = new String[ROWS.length][];",
        "",
        "    static {",
        "        for (int i = 0; i < ROWS.length; i++) {",
        "            int bar = ROWS[i].indexOf('|');",
        "            PROTOCOLS[i] = Integer.parseInt(ROWS[i].substring(0, bar));",
        "            NAMES[i] = ROWS[i].substring(bar + 1).split(\",\");",
        "            LABELS[i] = NAMES[i].length == 1",
        "                    ? NAMES[i][0]",
        "                    : NAMES[i][0] + \"-\" + NAMES[i][NAMES[i].length - 1];",
        "        }",
        "    }",
        "",
        "    private VBVReleases() {}",
        "",
        "    /** The releases that speak {@code protocol}: \"26.4.1\" or \"1.20.3-1.20.4\"; null if none is listed. */",
        "    public static String label(int protocol) {",
        "        for (int i = 0; i < PROTOCOLS.length; i++) {",
        "            if (PROTOCOLS[i] == protocol) {",
        "                return LABELS[i];",
        "            }",
        "        }",
        "        return null;",
        "    }",
        "",
        "    /** The protocol of release {@code name} (\"1.8.8\", \"26.1.2\"), or -1 if no release has that name. */",
        "    public static int protocol(String name) {",
        "        if (name == null) {",
        "            return -1;",
        "        }",
        "        String wanted = name.trim();",
        "        for (int i = 0; i < NAMES.length; i++) {",
        "            for (String release : NAMES[i]) {",
        "                if (release.equals(wanted)) {",
        "                    return PROTOCOLS[i];",
        "                }",
        "            }",
        "        }",
        "        return -1;",
        "    }",
        "",
        "    /** The highest protocol of a release whose name starts with {@code prefix} (\"1.21.\"), or -1. */",
        "    public static int newest(String prefix) {",
        "        if (prefix == null || prefix.isEmpty()) {",
        "            return -1;",
        "        }",
        "        for (int i = 0; i < NAMES.length; i++) {",
        "            for (String release : NAMES[i]) {",
        "                if (release.startsWith(prefix)) {",
        "                    return PROTOCOLS[i];",
        "                }",
        "            }",
        "        }",
        "        return -1;",
        "    }",
        "}",
        "",
    ]
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--write", action="store_true", help=f"rewrite {JAVA.relative_to(REPO)}")
    args = parser.parse_args()

    rows = fetch_rows()
    print(f"{sum(len(names) for _, names in rows)} releases in {len(rows)} protocols")
    rendered = render_java(rows)
    if args.write:
        JAVA.write_text(rendered, encoding="utf-8")
        print(f"wrote {JAVA.relative_to(REPO)}")
        return 0
    current = JAVA.read_text(encoding="utf-8") if JAVA.is_file() else ""
    if current == rendered:
        print(f"{JAVA.relative_to(REPO)} matches the game files")
        return 0
    print(f"{JAVA.relative_to(REPO)} is out of date; run this script with --write", file=sys.stderr)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
