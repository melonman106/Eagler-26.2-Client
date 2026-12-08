#!/usr/bin/env python3
"""Build the Minecraft 26.3 client source into one standalone HTML file.

The chain, in the order this script runs it:

  1. obtain the official 26.3 client JAR and check its exact size and SHA-256;
  2. decompile it with the patcher's pinned Vineflower 1.12.0 on Java 17 and
     check the pinned 7,301-file baseline manifest;
  3. export the accepted 26.2 source patch set from the public 26.2 workspace
     (checked against its accepted SHA-256) and replay it onto the 26.3 source
     as a three-way merge with ``port_263.py``;
  4. seed the merged tree into the public 26.2 build workspace, with the
     dependency versions the 26.3 client declares;
  4b. when ``--port-bundle`` names an external 26.3 port bundle, apply it to the
     staged tree before compiling (the bundle is a release input, like the 26.2
     one, and is never stored in this repository);
  5. compile the result with Java 25;
  6. package it with the Wasm toolchain (``npm run build:single``).

Step 3 is the unfinished part when no 26.3 port bundle is supplied: the replay
is a re-targeting aid, not a port, and is not known to compile. A finished port
is consumed with ``--port-bundle`` (an external, hash-pinned release input; see
``tools/port_bundle_263.py``), which is applied to the staged tree before the
compile. The script never writes an HTML file it cannot back with a successful
Java compile. When the staged source does not compile it records the measured
diagnostics and exits 3.

Steps 5 and 6 both emit Java 25 bytecode, because 26.3 source can need 25
preview features. The Wasm linker in the pinned 26.2 workspace documents
support only through Java 24, so a first successful compile may still need a
linker update before the HTML packages.

Exit codes:
    0  the single HTML file was written, or --skip-html stopped after a clean compile
    3  the staged 26.3 source does not compile yet (the replay without a port bundle)
    4  another pipeline step failed (bad input, download, or tool failure)

Nothing here distributes Minecraft code: the JAR is downloaded from Mojang's
own URL at run time and every generated tree stays in ``--work``.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import java_merge
import port_bundle_263

CLIENT_URL = "https://piston-data.mojang.com/v1/objects/e877b6a07acd633fb3bb475002175cec036e7b87/client.jar"
CLIENT_SHA1 = "e877b6a07acd633fb3bb475002175cec036e7b87"
CLIENT_SHA256 = "4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d"
CLIENT_SIZE = 41_483_720

VINEFLOWER_URL = "https://repo1.maven.org/maven2/org/vineflower/vineflower/1.12.0/vineflower-1.12.0.jar"
VINEFLOWER_SHA256 = "1dfcfe974395734fa467ce620661c7623d05ba83670de0529b1fbd63ff548b9d"

BASELINE_FILE_COUNT = 7301
BASELINE_MANIFEST_SHA256 = "1e546ee328faa880ae010416ee8a5293339855dbe0f2e5872e81455549776306"

#: The public 26.2 workspace and the commit workflow 02 builds from. Every
#: public commit exports the same source patch bundle, so this is also the
#: bundle identity check for the merge inputs.
U2_REPO = "https://github.com/kingjoeishere/Eaglercraft-26.2-u2-workspace.git"
U2_COMMIT = "f0dafd1e3c1fb39006735ffc0bc6fd879fa98de3"
SOURCE_BUNDLE_SHA256 = "a8433093e9967ab1894ab55c9ffc967d548c23a93921be5aa18b4d539ca595af"

#: 26.3 renders its dependency set from its own version JSON; the 26.2 workspace
#: pins the 26.2 versions. These are the coordinates that differ.
GAME_PINS = (
    ("com.mojang:authlib:9.0.75", "com.mojang:authlib:10.0.77"),
    ("com.mojang:brigadier:1.3.10", "com.mojang:brigadier:1.3.11"),
    ("com.mojang:jtracy:1.0.37", "com.mojang:jtracy:1.14.38"),
    ("4.2.15.Final", "4.2.16.Final"),
    ("org.joml:joml:1.10.8", "org.joml:joml:1.10.9"),
)

LWJGL_TARGET_VERSION = "3.4.3"
LWJGL_RE = re.compile(r"(org\.lwjgl:[A-Za-z0-9._-]+):3\.4\.1\b")

COMPILE_ERROR_RE = re.compile(r"^(?P<file>.*?\.java):(?P<line>\d+): error: (?P<message>.*)$")
#: javac parse failures. The pinned 26.3 decompilation has none of these, so a
#: file that reports one was damaged by the line merge and is repaired below.
SYNTAX_ERRORS = frozenset(
    {
        "';' expected",
        "'else' without 'if'",
        "'finally' without 'try'",
        "'try' without 'catch', 'finally' or resource declarations",
        "<identifier> expected",
        "class, interface, enum, or record expected",
        "compact source file should not have package declaration",
        "illegal start of expression",
        "illegal start of type",
        "orphaned case",
        "'}' expected",
        "'{' expected",
        "')' expected",
        "not a statement",
        "reached end of file while parsing",
        "statements not expected outside of methods and initializers",
        "invalid method declaration; return type required",
    }
)
MAX_MERGE_REPAIRS = 2
COMPILE_CAP_MIB = {
    "EAGLER_LINK_CAP_MIB": "13312",
    "EAGLER_LINK_HEAP_MIB": "11264",
    "EAGLER_SERVER_LINK_CAP_MIB": "13312",
    "EAGLER_SERVER_LINK_HEAP_MIB": "11264",
    "EAGLER_BUILD_CAP_MIB": "13312",
    "EAGLER_BROTLI_QUALITY": "6",
    "EAGLER_COMPRESS_JOBS": "3",
}


#: The edits workflow 02 applies to the packager for a lean build, with the
#: source text as published upstream. Keep the two lists in step.
PACKAGER_PATCHES = (
    (
        "if (!fs.existsSync(musicSource)) {\n"
        "  fail(`missing music EPK at ${musicSource}; build the regular TeaVM web assets first`);\n"
        "}",
        "if (withMusic && !fs.existsSync(musicSource)) {\n"
        "  fail(`missing music EPK at ${musicSource}; build the regular TeaVM web assets first`);\n"
        "}",
    ),
    (
        "if (withoutMusic && !liteBuild) {\n"
        "  const musicPack = spawnSync(process.execPath, [",
        "if (withoutMusic && !liteBuild && fs.existsSync(musicSource)) {\n"
        "  const musicPack = spawnSync(process.execPath, [",
    ),
    (
        '} else if (liteBuild) {\n'
        '  console.log("[single-html] Lite mode: optional music pack export skipped");\n'
        "}",
        "} else if (withoutMusic && !liteBuild) {\n"
        '  console.log("[single-html] No music.epk present; optional music pack export skipped");\n'
        "} else if (liteBuild) {\n"
        '  console.log("[single-html] Lite mode: optional music pack export skipped");\n'
        "}",
    ),
    (
        "if (withoutMusic && outputBytes > target && !diagnosticBuild && !fastPackage) {\n"
        "  fail(`lean standalone exceeded the size target by ${(outputBytes - target).toLocaleString()} bytes`);\n"
        "}",
        "if (withoutMusic && outputBytes > target && !diagnosticBuild && !fastPackage) {\n"
        '  console.log("[single-html] Standalone size target exceeded; continuing because output size is unrestricted");\n'
        "}",
    ),
)


class BuildError(RuntimeError):
    """A step other than the 26.3 compile failed."""


#: The last stage that started, so a failed run can say where it stopped.
CURRENT_STAGE = "start"


def log(message: str) -> None:
    print(f"[26.3] {message}", flush=True)


def stage(name: str) -> None:
    global CURRENT_STAGE
    CURRENT_STAGE = name
    print(f"PROGRESS stage={name}", flush=True)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(4 * 1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def run(command: list[str], *, cwd: Path | None = None, env: dict[str, str] | None = None) -> None:
    log("$ " + " ".join(command))
    completed = subprocess.run(command, cwd=str(cwd) if cwd else None, env=env)
    if completed.returncode != 0:
        raise BuildError(f"exit code {completed.returncode} from: {' '.join(command)}")


def run_logged(command: list[str], log_path: Path, *, cwd: Path, env: dict[str, str] | None = None) -> int:
    """Run a command, streaming and keeping its output. Returns the exit code."""
    log("$ " + " ".join(command))
    log_path.parent.mkdir(parents=True, exist_ok=True)
    with log_path.open("w", encoding="utf-8", errors="replace") as stream:
        process = subprocess.Popen(
            command,
            cwd=str(cwd),
            env=env,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            errors="replace",
            bufsize=1,
        )
        assert process.stdout is not None
        for line in process.stdout:
            stream.write(line)
            print(line, end="", flush=True)
        return process.wait()


def download(url: str, destination: Path, expected_sha256: str, expected_size: int | None = None) -> Path:
    if destination.is_file():
        if sha256_file(destination) == expected_sha256:
            log(f"reusing verified download {destination.name}")
            return destination
        log(f"{destination.name} does not match its pinned hash; downloading again")
        destination.unlink()
    destination.parent.mkdir(parents=True, exist_ok=True)
    temporary = destination.with_name(destination.name + ".part")
    for attempt in range(1, 4):
        log(f"downloading {url} (attempt {attempt})")
        try:
            request = urllib.request.Request(url, headers={"User-Agent": "eaglercraft-26.3-build"})
            with urllib.request.urlopen(request, timeout=180) as response, temporary.open("wb") as stream:
                shutil.copyfileobj(response, stream, 1024 * 1024)
            break
        except (urllib.error.URLError, OSError) as error:
            if temporary.exists():
                temporary.unlink()
            if attempt == 3:
                raise BuildError(f"could not download {url}: {error}") from error
            log(f"download attempt {attempt} failed ({error}); retrying")
            time.sleep(2 * attempt)
    digest = sha256_file(temporary)
    if expected_size is not None and temporary.stat().st_size != expected_size:
        temporary.unlink()
        raise BuildError(f"{destination.name} has the wrong size")
    if digest != expected_sha256:
        temporary.unlink()
        raise BuildError(f"{destination.name} has the wrong SHA-256: {digest}")
    os.replace(temporary, destination)
    return destination


def resolve_java_home(value: str | None, label: str) -> Path | None:
    """Accept a JDK home or a java executable and return the home."""
    if not value:
        return None
    path = Path(value).expanduser().resolve()
    if path.name == "java" and path.parent.name == "bin":
        return path.parent.parent
    return path


def java_executable(value: str | None, label: str) -> str | None:
    home = resolve_java_home(value, label)
    if home is None:
        return None
    candidate = home / "bin" / "java"
    if not candidate.is_file():
        raise BuildError(f"{label} does not look like a Java home: {home}")
    return str(candidate)


def ensure_patcher_jar(patcher_root: Path, javac_home: Path | None) -> Path:
    jar = patcher_root / "patcher" / "java-cli" / "build" / "eaglercraft-26.2-java-cli.jar"
    env = dict(os.environ)
    if javac_home is not None:
        env["JAVA_HOME"] = str(javac_home)
        env["PATH"] = f"{javac_home / 'bin'}{os.pathsep}{env.get('PATH', '')}"
    stage("build-patcher")
    run(["bash", str(patcher_root / "patcher" / "java-cli" / "build.sh")], env=env)
    if not jar.is_file():
        raise BuildError("the patcher build did not produce its CLI jar")
    return jar


def ensure_workspace(work: Path, repo: str, commit: str, provided: Path | None) -> Path:
    stage("fetch-26.2-workspace")
    target = provided.expanduser().resolve() if provided else work / "u2"
    if target.is_dir():
        head = subprocess.run(
            ["git", "-C", str(target), "rev-parse", "HEAD"],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
        )
        if head.returncode != 0 or not head.stdout.strip().startswith(commit):
            raise BuildError(
                f"{target} is not the pinned 26.2 workspace commit {commit}; "
                "pass a clean --u2-dir or use a fresh --work"
            )
        log(f"reusing 26.2 workspace at {target}")
    else:
        run(["git", "clone", "--no-tags", "--filter=blob:none", repo, str(target)], cwd=work)
        run(["git", "-C", str(target), "fetch", "--no-tags", "--depth", "1", "origin", commit])
        run(["git", "-C", str(target), "checkout", "--detach", commit])
    for required in ("game/src/main/java", "game/src/main/resources", "source", "wasm-toolchain/build-single-html.js", "package.json", "gradlew"):
        if not (target / required).exists():
            raise BuildError(f"the 26.2 workspace is missing {required}")
    return target


def decompile(jar: Path, vineflower: Path, java17: str, work: Path, patcher_jar: Path) -> Path:
    output = work / "263-source"
    receipt_path = output / "receipt.json"
    if receipt_path.is_file():
        receipt = json.loads(receipt_path.read_text(encoding="utf-8"))
        source = output / "source"
        on_disk = sum(1 for _ in source.rglob("*.java")) if source.is_dir() else 0
        if (
            receipt.get("status") == "decompiled-source-ready"
            and receipt.get("final_java_file_count") == BASELINE_FILE_COUNT
            and receipt.get("final_manifest_sha256") == BASELINE_MANIFEST_SHA256
            and on_disk == BASELINE_FILE_COUNT
        ):
            log("reusing the pinned 26.3 decompilation")
            return source
    stage("decompile-26.3")
    if output.exists():
        shutil.rmtree(output)
    env = dict(os.environ)
    env["JAVA_HOME"] = str(Path(java17).resolve().parent.parent)
    run(
        [
            java17, "-jar", str(patcher_jar), "create-dev",
            "--jar", str(jar),
            "--output", str(output),
            "--vineflower", str(vineflower),
            "--java17", java17,
            "--expected-baseline-file-count", str(BASELINE_FILE_COUNT),
            "--expected-baseline-manifest-sha256", BASELINE_MANIFEST_SHA256,
        ],
        env=env,
    )
    receipt = json.loads(receipt_path.read_text(encoding="utf-8"))
    if receipt.get("final_java_file_count") != BASELINE_FILE_COUNT:
        raise BuildError("the 26.3 decompilation does not match the pinned baseline")
    return output / "source"


def export_26_2_bundle(patcher_root: Path, workspace: Path, work: Path) -> Path:
    """Export the accepted 26.2 source patch set and check its identity."""
    stage("export-26.2-patches")
    archive = work / "source-patch-bundle.zip"
    java_only = work / "vanilla-262-java"
    if not java_only.is_dir():
        copied = 0
        for source in (workspace / "source").rglob("*.java"):
            if not source.is_file():
                continue
            destination = java_only / source.relative_to(workspace / "source")
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, destination)
            copied += 1
        if copied == 0:
            raise BuildError("the 26.2 workspace has no javac source to export")
        log(f"copied {copied} Java files from the 26.2 workspace source/ tree")
    if archive.is_file() and sha256_file(archive) == SOURCE_BUNDLE_SHA256:
        log("reusing the accepted 26.2 source patch bundle")
        return archive
    run(
        [
            sys.executable, str(patcher_root / "patcher" / "source-patches" / "export_source_patches.py"), "export",
            "--base", str(java_only),
            "--final", str(workspace / "game" / "src" / "main" / "java"),
            "--output", str(work / "source-patch"),
            "--archive", str(archive),
        ],
        cwd=patcher_root,
    )
    digest = sha256_file(archive)
    if digest != SOURCE_BUNDLE_SHA256:
        raise BuildError(
            "the exported 26.2 source patch bundle is not the accepted identity "
            f"({digest}); the workspace or the export inputs changed"
        )
    return archive


def port_to_263(patcher_root: Path, workspace: Path, decompiled: Path, work: Path, resolve: str) -> tuple[Path, dict]:
    stage("port-26.3")
    # Keep the replayed 26.2 tree: the build workspace gets the merged tree in
    # its place, and the merge repair below needs the original to merge from.
    snapshot = work / "patched-262-java"
    if not snapshot.is_dir() and not (work / ".staged").is_file():
        shutil.copytree(workspace / "game" / "src" / "main" / "java", snapshot)
    merged = work / "merged-java"
    report_path = work / "port-report.json"
    if merged.is_dir() and report_path.is_file():
        previous = json.loads(report_path.read_text(encoding="utf-8"))
        if previous.get("resolve") != resolve:
            raise BuildError(
                "the previous merge used a different conflict side; use a fresh --work"
            )
        on_disk = sum(1 for _ in merged.rglob("*.java"))
        if on_disk == previous.get("counts", {}).get("output_files"):
            log("reusing the previous 26.3 merge")
            return merged, previous
        log("the previous merge is incomplete; merging again")
        shutil.rmtree(merged)
        report_path.unlink()
    run(
        [
            sys.executable, str(patcher_root / "tools" / "port_263.py"),
            "--base-262", str(work / "vanilla-262-java"),
            "--patched-262", str(workspace / "game" / "src" / "main" / "java"),
            "--target-263", str(decompiled),
            "--output", str(merged),
            "--report", str(report_path),
            "--map-by-basename",
            "--resolve", resolve,
        ]
    )
    return merged, json.loads(report_path.read_text(encoding="utf-8"))


def pin_26_3_dependencies(workspace: Path, merged: Path) -> None:
    """Point the 26.2 build at the dependency versions 26.3 declares."""
    stage("pin-26.3-dependencies")
    build_file = workspace / "game" / "build.gradle.kts"
    text = build_file.read_text(encoding="utf-8")
    original = text
    for old, new in GAME_PINS:
        if old not in text:
            raise BuildError(f"{build_file} no longer contains the pinned coordinate {old}")
        text = text.replace(old, new)
    text = LWJGL_RE.sub(lambda match: f"{match.group(1)}:{LWJGL_TARGET_VERSION}", text)
    references_sdl = any(
        "org.lwjgl.sdl" in path.read_text(encoding="utf-8", errors="replace")
        for path in merged.rglob("*.java")
    )
    if references_sdl and "lwjgl-sdl" not in text:
        anchor = 'implementation("org.lwjgl:lwjgl-shaderc:3.4.3")'
        if anchor not in text:
            raise BuildError("cannot find the LWJGL block to add lwjgl-sdl to")
        text = text.replace(anchor, anchor + '\n\timplementation("org.lwjgl:lwjgl-sdl:3.4.3")', 1)
        log("the 26.3 source uses org.lwjgl.sdl; added that dependency")
    if ":3.4.1" in text or "4.2.15.Final" in text:
        raise BuildError("26.2 dependency versions are still pinned in the build file")
    if text != original:
        build_file.write_text(text, encoding="utf-8")

    root_build = workspace / "build.gradle.kts"
    root_text = root_build.read_text(encoding="utf-8")
    if "--enable-preview" not in root_text:
        anchor = 'options.compilerArgs.add("-nowarn")'
        if anchor not in root_text:
            raise BuildError("cannot find the compiler argument block in the root build file")
        root_text = root_text.replace(
            anchor,
            anchor + '\n\t\toptions.compilerArgs.add("--enable-preview")',
            1,
        )
        root_build.write_text(root_text, encoding="utf-8")

    settings = workspace / "settings.gradle.kts"
    settings_text = settings.read_text(encoding="utf-8")
    settings_text = re.sub(
        r'rootProject\.name = "[^"]*"',
        'rootProject.name = "eagler-26_3_port"',
        settings_text,
        count=1,
    )
    settings.write_text(settings_text, encoding="utf-8")

    # The packaging run does not use the compile step's CLI property, so pin the
    # same bytecode level in gradle.properties and both runs agree.
    properties = workspace / "gradle.properties"
    properties_text = properties.read_text(encoding="utf-8")
    if re.search(r"(?m)^eaglerJavaRelease=\d+$", properties_text):
        properties_text = re.sub(r"(?m)^eaglerJavaRelease=\d+$", "eaglerJavaRelease=25", properties_text)
    else:
        properties_text = properties_text.rstrip("\n") + "\neaglerJavaRelease=25\n"
    properties.write_text(properties_text, encoding="utf-8")


def stage_project(workspace: Path, merged: Path, work: Path) -> None:
    """Put the merged 26.3 Java tree into the 26.2 build workspace."""
    stage("stage-project")
    marker = work / ".staged"
    destination = workspace / "game" / "src" / "main" / "java"
    files = sum(1 for _ in merged.rglob("*.java"))
    if marker.is_file():
        previous = json.loads(marker.read_text(encoding="utf-8"))
        staged = sum(1 for _ in destination.rglob("*.java"))
        if previous.get("files") == files and staged == files:
            log(f"reusing the staged tree ({staged} Java files)")
            return
        raise BuildError(
            f"{workspace} already holds a different staged tree; use a fresh --work or a fresh --u2-dir"
        )
    shutil.rmtree(destination)
    shutil.copytree(merged, destination)
    pin_26_3_dependencies(workspace, merged)
    marker.write_text(json.dumps({"files": files, "merged": str(merged)}) + "\n", encoding="utf-8")
    log(f"staged {files} merged Java files into {destination}")


def check_port_state(work: Path, port_bundle: Path | None) -> None:
    """Refuse to report a bundle-ported tree as if the replay compiled.

    The staged tree is reused between runs, so a --work that holds a ported tree
    would otherwise compile with the bundle absent and the report would claim the
    replay itself reached zero diagnostics.
    """
    marker = work / ".port-bundle.json"
    if marker.is_file() and not port_bundle:
        try:
            previous = json.loads(marker.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            previous = {}
        raise BuildError(
            f"this --work holds a ported tree (port bundle {previous.get('sha256', 'unknown')}); "
            "pass --port-bundle or use a fresh --work"
        )


def apply_port_bundle(bundle: Path, expected_sha256: str | None, workspace: Path,
                     work: Path) -> dict:
    """Apply the external 26.3 port bundle to the staged tree.

    This is how a finished 26.3 port is consumed without storing Minecraft
    source here: the bundle is a release input, pinned by SHA-256, and every
    file it writes is verified against the manifest before the tree is touched.
    """
    stage("apply-port-bundle")
    archive = bundle.expanduser().resolve()
    tree = workspace / "game" / "src" / "main" / "java"
    marker = work / ".port-bundle.json"
    work.mkdir(parents=True, exist_ok=True)
    if not archive.is_file():
        raise BuildError(f"the port bundle does not exist: {archive}")
    digest = port_bundle_263.sha256_file(archive)
    if expected_sha256 is not None and digest != expected_sha256.lower():
        raise BuildError(f"{archive} has SHA-256 {digest}, not the pinned {expected_sha256.lower()}")
    if marker.is_file():
        previous = json.loads(marker.read_text(encoding="utf-8"))
        if previous.get("sha256") != digest:
            raise BuildError(
                f"this --work already holds port bundle {previous.get('sha256')}; "
                "use a fresh --work for a different bundle"
            )
        current = port_bundle_263.tree_digest(tree)
        if previous.get("tree_digest") != current:
            raise BuildError(
                "the staged tree changed after the port bundle was applied; "
                "use a fresh --work and re-apply the bundle"
            )
        log(f"reusing the applied 26.3 port bundle (SHA-256 {digest})")
        previous["reused"] = True
        return previous
    try:
        result = port_bundle_263.apply_bundle(archive, tree, expected_sha256)
    except port_bundle_263.BundleError as error:
        raise BuildError(str(error)) from error
    result["tree_digest"] = port_bundle_263.tree_digest(tree)
    marker.write_text(json.dumps(result, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    log(
        f"applied the 26.3 port bundle ({result['written']} files, {result['removed']} removed, "
        f"SHA-256 {result['sha256']})"
    )
    return result


def reported_error_count(log_text: str, fallback: int) -> int:
    """javac's own total; Gradle prints its diagnostic list twice."""
    matches = re.findall(r"(?m)^\s*(\d+) errors?$", log_text)
    return int(matches[-1]) if matches else fallback


def compile_game(workspace: Path, java25_home: Path, work: Path) -> dict:
    stage("compile-26.3")
    log_path = work / "logs" / "gradle-compile.log"
    env = dict(os.environ)
    env["JAVA_HOME"] = str(java25_home)
    env["PATH"] = f"{java25_home / 'bin'}{os.pathsep}{env.get('PATH', '')}"
    env.pop("JAVA_TOOL_OPTIONS", None)
    env.pop("JDK_JAVA_OPTIONS", None)
    env.pop("_JAVA_OPTIONS", None)
    code = run_logged(
        [
            str(workspace / "gradlew"), ":game:compileJava",
            "--no-daemon", "--console=plain", "-PeaglerJavaRelease=25",
        ],
        log_path,
        cwd=workspace,
        env=env,
    )
    text = log_path.read_text(encoding="utf-8", errors="replace")
    java_root = workspace / "game" / "src" / "main" / "java"
    errors: list[tuple[str, int, str]] = []
    for line in text.splitlines():
        match = COMPILE_ERROR_RE.match(line.strip())
        if not match:
            continue
        source = Path(match.group("file"))
        try:
            relative = source.relative_to(java_root).as_posix()
        except ValueError:
            relative = source.name
        errors.append((relative, int(match.group("line")), match.group("message")))
    unique = sorted(set(errors))
    raw_errors = reported_error_count(text, len(errors))
    syntax_files = syntax_damaged_files(unique)
    symbol_files = sorted(
        {relative for relative, _, message in unique if "cannot find symbol" in message}
    )
    merge_damaged = sorted(set(syntax_files) | set(symbol_files))
    messages: dict[str, int] = {}
    files: dict[str, int] = {}
    for relative, _, message in unique:
        messages[message] = messages.get(message, 0) + 1
        files[relative] = files.get(relative, 0) + 1
    syntax_limited = any(message in SYNTAX_ERRORS for message in messages)
    return {
        "exit_code": code,
        "status": "compiled" if code == 0 else "failed",
        "raw_errors": raw_errors,
        "unique_errors": len(unique),
        "syntax_errors_first": syntax_limited,
        "errors_by_message": dict(sorted(messages.items(), key=lambda item: (-item[1], item[0]))),
        "errors_by_file": dict(sorted(files.items(), key=lambda item: (-item[1], item[0]))),
        "sample_errors": sample_errors_one_per_file(unique),
        "syntax_files": syntax_files,
        "symbol_files": symbol_files,
        "merge_damaged_files": merge_damaged,
        "log_tail": [line for line in text.splitlines() if line.strip()][-12:],
        "log": str(log_path),
    }


PACKAGE_CASCADE = "compact source file should not have package declaration"


def sample_errors_one_per_file(errors: list[tuple[str, int, str]], limit: int = 20) -> list[str]:
    """First error of every file, then the remaining errors, so no file is hidden.

    javac reports "compact source file ... package declaration" at line 1 of every
    file whose class braces were knocked out by an earlier syntax error; taking
    that as a file's sample would hide the real defect, so it is filtered first.
    """
    errors = [error for error in errors if PACKAGE_CASCADE not in error[2]] or errors
    samples: list[str] = []
    seen: set[str] = set()
    for relative, line, message in errors:
        if relative in seen:
            continue
        seen.add(relative)
        samples.append(f"{relative}:{line}: {message}")
    for relative, line, message in errors:
        sample = f"{relative}:{line}: {message}"
        if sample not in samples:
            samples.append(sample)
    return samples[:limit]


def compile_failed_without_diagnostics(result: dict) -> bool:
    """True when Gradle failed but javac reported nothing (toolchain, OOM, deps).

    That is an infrastructure failure, not the expected unfinished-port state,
    so it must not be labelled as one.
    """
    return result.get("status") == "failed" and not result.get("unique_errors")


def format_compile_digest(result: dict, limit: int = 8) -> list[str]:
    """The failure summary printed to the step log, so the artifact is optional."""
    lines = [
        f"the re-targeted 26.3 source does not compile: {result.get('unique_errors', 0)} distinct of "
        f"{result.get('raw_errors', 0)} reported errors",
    ]
    worst = list(result.get("errors_by_file", {}).items())[:limit]
    if worst:
        lines.append("  worst files:")
        for relative, count in worst:
            lines.append(f"    {relative}: {count}")
    # Sampling already drops the package-declaration cascade; keep the filter for
    # reports written by older versions.
    samples = [
        sample for sample in result.get("sample_errors", []) if PACKAGE_CASCADE not in sample
    ][:limit]
    if not samples:
        samples = list(result.get("sample_errors", []))[:limit]
    if samples:
        lines.append("  first errors:")
        for sample in samples:
            lines.append(f"    {sample}")
    if result.get("syntax_errors_first"):
        lines.append("  (javac stops at the syntax errors, so this count is a floor)")
    if result.get("log"):
        lines.append(f"  full log: {result['log']}")
    return lines


def repair_until_stable(enabled: bool, compile_result: dict, work: Path, workspace: Path,
                        compile_again) -> tuple[dict, list[dict]]:
    """Re-merge the files the line merge damaged and compile again.

    Two diagnostics can mean merge damage: a file that does not parse (the 26.3
    decompilation has none, so this is always the merge) and a caller whose
    declaration the merge left on the other side (`cannot find symbol`, which
    the decompiler also produces, so a file Eaglercraft never touched is left
    alone). Each file is attempted once. A file that still does not parse after
    its own repair is replaced with the 26.3 source; a file that parses but has
    semantic errors is left as it is, because replacing it would delete the port
    from it, not repair it.
    """
    repairs: list[dict] = []
    attempted: set[str] = set()
    forced: set[str] = set()
    for _ in range(MAX_MERGE_REPAIRS if enabled else 0):
        damaged = list(compile_result.get("merge_damaged_files") or [])
        fresh = [name for name in damaged if name not in attempted]
        # Only structure is worth giving up a file's Eaglercraft changes for.
        repeat = [
            name for name in (compile_result.get("syntax_files") or [])
            if name in attempted and name not in forced
        ]
        if not fresh and not repeat:
            break
        attempted.update(fresh)
        forced.update(repeat)
        triggers = {
            name: "parse" if name in (compile_result.get("syntax_files") or []) else "symbol"
            for name in fresh + repeat
        }
        repaired = repair_merge_damage(fresh + repeat, work, workspace, force_source=set(repeat))
        if not repaired:
            break
        for item in repaired:
            item["trigger"] = triggers.get(item["file"], "unknown")
        repairs.extend(repaired)
        log(
            f"repaired {len(repaired)} file(s) the line merge damaged"
            f" ({len(repeat)} from the 26.3 source); compiling again"
        )
        compile_result = compile_again()
    return compile_result, repairs


def syntax_damaged_files(errors: list[tuple[str, int, str]]) -> list[str]:
    """Files whose diagnostics are parse failures, not type errors."""
    return sorted(
        {
            relative
            for relative, _, message in errors
            if any(token in message for token in SYNTAX_ERRORS)
        }
    )


def verified_patched_tree(work: Path) -> Path | None:
    """The pristine 26.2 tree, or None when the copy cannot be trusted.

    `port_to_263` copies the workspace before staging. Reusing a workspace that
    was already staged gives that copy the 7,392-file merged tree instead, so
    the file count is checked against the merge report before it is used.
    """
    snapshot = work / "patched-262-java"
    report_path = work / "port-report.json"
    if not snapshot.is_dir() or not report_path.is_file():
        return None
    try:
        expected = json.loads(report_path.read_text(encoding="utf-8"))["counts"]["patched_files"]
    except (json.JSONDecodeError, KeyError, OSError):
        return None
    on_disk = sum(1 for _ in snapshot.rglob("*.java"))
    if on_disk != expected:
        log(
            f"the 26.2 tree kept at {snapshot} has {on_disk} Java files, not the {expected} the "
            "patch set has; the merge repair will use the 26.3 source instead"
        )
        return None
    return snapshot


def repair_merge_damage(files: list[str], work: Path, workspace: Path,
                        force_source: set[str] | None = None) -> list[dict]:
    """Re-merge, at Java member granularity, the files the line merge damaged.

    The line merge splices both sides' edits together inside one method, which
    is how a body ends up with an orphaned `else`, a second `}`, or a caller
    whose declaration went to the other side. The member merge keeps whole
    members, so its result parses and its declarations match its callers. It is
    only used for files javac names, so code the line merge got right is left
    alone. When the member merge cannot produce a balanced file, or a file is
    still reported after one, the 26.3 source is used, which always parses.
    """
    forced = force_source or set()
    stage("repair-merge-damage")
    target_root = work / "263-source" / "source"
    base_root = work / "vanilla-262-java"
    patched_root = verified_patched_tree(work)
    merged_root = work / "merged-java"
    staged_root = workspace / "game" / "src" / "main" / "java"
    repaired: list[dict] = []
    for relative in files:
        target = target_root / relative
        if not target.is_file():
            continue
        target_text = target.read_text(encoding="utf-8", errors="surrogateescape")
        outcome: dict = {"file": relative, "mode": "26.3-source"}
        source = target_text
        if relative in forced:
            outcome["reason"] = "still does not parse after a member merge"
            for destination in (merged_root / relative, staged_root / relative):
                destination.parent.mkdir(parents=True, exist_ok=True)
                destination.write_text(source, encoding="utf-8", errors="surrogateescape", newline="")
            repaired.append(outcome)
            continue
        base = base_root / relative
        patched = patched_root / relative if patched_root is not None else None
        if patched is not None and base.is_file() and patched.is_file():
            base_text = base.read_text(encoding="utf-8", errors="surrogateescape")
            patched_text = patched.read_text(encoding="utf-8", errors="surrogateescape")
            if base_text == patched_text:
                # Eaglercraft never touched this file, so the diagnostic is the
                # decompiler's own; merging it would only rewrite identical text.
                continue
            merged_text, info, reason = java_merge.reconcile_checked(
                target_text,
                base_text,
                patched_text,
            )
            if merged_text is None:
                outcome["reason"] = reason
            else:
                outcome = {
                    "file": relative,
                    "mode": "member-merge",
                    "conceded_total": len(info.conceded),
                    "conceded": info.conceded[:10],
                    "conceded_truncated": max(0, len(info.conceded) - 10),
                    "dropped_total": len(info.dropped),
                    "dropped": info.dropped[:10],
                    "dropped_truncated": max(0, len(info.dropped) - 10),
                    "imports_replaced_total": len(info.imports_replaced),
                    "imports_replaced": info.imports_replaced[:10],
                    "imports_replaced_truncated": max(0, len(info.imports_replaced) - 10),
                }
                source = merged_text
        else:
            # Nothing to merge from (a 26.3-only class, or an unverified 26.2
            # tree): leave the line merge alone rather than claim a repair.
            continue
        for destination in (merged_root / relative, staged_root / relative):
            destination.parent.mkdir(parents=True, exist_ok=True)
            destination.write_text(source, encoding="utf-8", errors="surrogateescape", newline="")
        repaired.append(outcome)
    return repaired


def patch_single_html_packager(workspace: Path) -> None:
    """Allow a lean standalone build when no music.epk is produced.

    Applies PACKAGER_PATCHES, the same edits workflow 02 applies inline; keep
    the two in step when the upstream toolchain changes.
    """
    path = workspace / "wasm-toolchain" / "build-single-html.js"
    text = path.read_text(encoding="utf-8")
    original = text
    for old, new in PACKAGER_PATCHES:
        # Some replacements contain their own original text, so the finished
        # form has to be checked before the source form.
        if new in text:
            continue
        if old not in text:
            raise BuildError(f"cannot find the packager text to patch: {old.splitlines()[0]}")
        text = text.replace(old, new, 1)
    if text != original:
        path.write_text(text, encoding="utf-8")
        log(f"patched the standalone packager for a lean build ({len(PACKAGER_PATCHES)} edits)")


def build_html(workspace: Path, java25_home: Path, sounds: Path, output: Path, work: Path) -> Path:
    stage("build-single-html")
    if not sounds.is_file():
        raise BuildError(f"the sounds archive is missing: {sounds}")
    patch_single_html_packager(workspace)
    web = workspace / "target_teavm_wasm_gc" / "build" / "web"
    web.mkdir(parents=True, exist_ok=True)
    shutil.copy2(sounds, web / "sounds.epk")
    env = dict(os.environ)
    env.update(COMPILE_CAP_MIB)
    # The packager shells out to gradlew for the TeaVM link, so it needs the
    # same Java 25 the compile used, not whatever the caller's shell had.
    env["JAVA_HOME"] = str(java25_home)
    env["PATH"] = f"{java25_home / 'bin'}{os.pathsep}{env.get('PATH', '')}"
    if shutil.which("npm") is None:
        raise BuildError("npm is not on PATH")
    run(["npm", "ci", "--ignore-scripts", "--no-audit", "--no-fund"], cwd=workspace, env=env)
    log_path = work / "logs" / "build-single-html.log"
    code = run_logged(
        ["npm", "run", "build:single", "--", "--output", str(output)],
        log_path,
        cwd=workspace,
        env=env,
    )
    if code != 0:
        raise BuildError(f"the standalone package step exited with {code}; see {log_path}")
    if not output.is_file() or output.stat().st_size == 0:
        raise BuildError("the packager did not write the standalone HTML file")
    return output


STATUS_LABELS = {
    "html-built": "HTML built",
    "compiled": "source compiled; packaging skipped",
    "port-not-compiling": "the re-targeted 26.3 source does not compile",
    "pipeline-failed": "the pipeline stopped before the HTML was built",
}


def write_report(work: Path, report: dict) -> None:
    report["stage"] = CURRENT_STAGE
    (work / "build-report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    status = report["status"]
    lines = [
        "## Eaglercraft 26.3 single HTML",
        "",
        f"- Status: **{STATUS_LABELS.get(status, status)}**",
        f"- Official 26.3 client: `{CLIENT_SHA256}` ({CLIENT_SIZE:,} bytes)",
    ]
    port = report.get("port")
    if port:
        counts = port["counts"]
        lines.append(
            f"- Merge: `{port['resolve']}` conflicts, {counts['output_files']} output Java files "
            f"({counts['merged_clean']} clean, {counts['resolved']} resolved, "
            f"{counts['target_missing']} unmapped)"
        )
    compile_result = report.get("compile")
    if compile_result:
        lines.append(
            f"- Java compile: **{compile_result['status']}** "
            f"({compile_result['unique_errors']} distinct of {compile_result['raw_errors']} reported errors)"
        )
        if compile_result["errors_by_message"]:
            lines.extend(["", "| Compile error | Count |", "| --- | --- |"])
            for message, count in list(compile_result["errors_by_message"].items())[:15]:
                safe = message.replace("|", "\\|")
                lines.append(f"| `{safe}` | {count} |")
        if compile_result["errors_by_file"]:
            lines.extend(["", "| File | Errors |", "| --- | --- |"])
            for relative, count in list(compile_result["errors_by_file"].items())[:10]:
                lines.append(f"| `{relative}` | {count} |")
        if compile_result["syntax_errors_first"]:
            files = len(compile_result["errors_by_file"])
            note = (
                f"javac stops before type attribution while syntax errors remain, so this "
                f"count is a floor: {files} file(s) above still carry structural damage, and "
                "only then can the remaining semantic errors be measured."
            )
            if report.get("merge_repairs"):
                note += (
                    " The merge-damaged files were already re-merged before this compile, so "
                    "what remains is either a second splice in the same file or a defect the "
                    "member merge could not place."
                )
            lines.extend(["", note])
    repairs = report.get("merge_repairs") or []
    if repairs:
        member = sum(1 for item in repairs if item["mode"] == "member-merge")
        lines.extend(
            [
                "",
                "### Merge repair",
                "",
                f"The line merge damaged {len(repairs)} file(s): they either did not parse or "
                "named a declaration it had left on the other side. "
                f"{member} were re-merged at Java member granularity (whole members instead of "
                "spliced lines)"
                + (
                    f", and {len(repairs) - member} were replaced with the 26.3 source, which "
                    "drops their Eaglercraft changes."
                    if len(repairs) > member
                    else "."
                ),
                "",
            ]
        )
        for item in repairs[:12]:
            detail = f"{item['mode']} ({item.get('trigger', '?')})"
            if item.get("conceded_total"):
                detail += f", {item['conceded_total']} member(s) left to 26.3"
            if item.get("conceded_truncated"):
                detail += f" (+{item['conceded_truncated']} more)"
            if item.get("imports_replaced_total"):
                detail += f", {item['imports_replaced_total']} import(s) rebound to 26.3"
            if item["mode"] == "26.3-source":
                detail += ", Eaglercraft changes in this file are gone"
            if item.get("reason"):
                detail += f", {item['reason']}"
            lines.append(f"- `{item['file']}`: {detail}")
        if len(repairs) > 12:
            lines.append(f"- and {len(repairs) - 12} more in `build-report.json`")
    if report.get("html"):
        lines.extend(["", f"- HTML: `{report['html']['path']}` ({report['html']['bytes']:,} bytes)"])
    if status == "pipeline-failed":
        lines.extend(
            [
                "",
                f"The pipeline stopped at stage `{report.get('stage')}`: {report.get('error')}. "
                "No HTML was produced.",
            ]
        )
    elif status == "compiled":
        lines.extend(
            [
                "",
                "The re-targeted 26.3 source compiled. This run was asked to stop before packaging "
                "(`build_html` was off), so no HTML was produced here.",
            ]
        )
    elif status != "html-built":
        lines.extend(
            [
                "",
                "The 26.3 client source does not compile yet, so no HTML was produced. "
                "This is the unfinished 26.2 → 26.3 port, not a packaging failure.",
            ]
        )
    (work / "build-report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(
        description=__doc__,
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    parser.add_argument("--work", required=True, type=Path, help="scratch directory (created if absent)")
    parser.add_argument("--client-jar", type=Path, help="official 26.3 client JAR (downloaded when absent)")
    parser.add_argument("--vineflower", type=Path, help="Vineflower 1.12.0 JAR (downloaded when absent)")
    parser.add_argument("--java17", help="Java 17 home or java executable for the decompiler")
    parser.add_argument("--java25", help="Java 25 home or java executable for the Gradle build")
    parser.add_argument("--u2-dir", type=Path, help="existing checkout of the pinned 26.2 workspace")
    parser.add_argument("--u2-repo", default=U2_REPO,
                        help="workspace to clone; a different one must still export the accepted patch bundle")
    parser.add_argument("--u2-commit", default=U2_COMMIT)
    parser.add_argument("--resolve", choices=("ours", "theirs", "markers"), default="ours",
                        help="conflict side for the 26.2 → 26.3 merge (default: ours, the 26.3 side; "
                             "'theirs' is for comparison only and gives a worse tree)")
    parser.add_argument("--output", type=Path, help="standalone HTML path (default: <work>/eaglercraft-26.3.html)")
    parser.add_argument("--sounds", type=Path, help="sounds.epk to embed (default: VBV/sounds.epk)")
    parser.add_argument("--port-bundle", type=Path,
                        help="external 26.3 port bundle (zip) to apply before compiling; "
                             "the bundle is not stored in this repository")
    parser.add_argument("--port-bundle-sha256",
                        help="refuse the port bundle unless it has this SHA-256")
    parser.add_argument("--skip-html", action="store_true", help="stop after the Java compile")
    parser.add_argument("--no-merge-repair", dest="repair_merge", action="store_false",
                        help="do not re-merge files the line merge broke into an unparseable or "
                             "symbol-less state (they stay in the compile diagnostics instead)")
    args = parser.parse_args()

    started = time.time()
    work = args.work.expanduser().resolve()
    work.mkdir(parents=True, exist_ok=True)
    patcher_root = Path(__file__).resolve().parents[1]
    repo_root = patcher_root.parent
    output = (args.output or (work / "eaglercraft-26.3.html")).expanduser().resolve()
    sounds = (args.sounds or (repo_root / "VBV" / "sounds.epk")).expanduser().resolve()
    report: dict = {
        "format": "eaglercraft-26.3-build-report-v1",
        "status": "started",
        "started_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(started)),
        "client": {"sha1": CLIENT_SHA1, "sha256": CLIENT_SHA256, "size": CLIENT_SIZE},
    }
    try:
        return build_263(args, report, started, work, patcher_root, output, sounds)
    except BuildError as error:
        # Every failed run still leaves a report that names the stage it stopped at.
        report["status"] = "pipeline-failed"
        report["error"] = str(error)
        report["elapsed_seconds"] = round(time.time() - started, 1)
        write_report(work, report)
        print(f"ERROR: {error}", file=sys.stderr)
        return 4


REQUIRED_FREE_MIB = 4096


def build_263(args, report, started, work, patcher_root, output, sounds) -> int:
    # The decompiler reports a bare exit code when it cannot write its output,
    # so check for room first and say what is actually wrong.
    free_mib = shutil.disk_usage(work).free // (1024 * 1024)
    if free_mib < REQUIRED_FREE_MIB:
        raise BuildError(
            f"{work} has {free_mib} MiB free; the 26.3 sources and workspaces need about "
            f"{REQUIRED_FREE_MIB} MiB"
        )
    java25_home = resolve_java_home(args.java25, "--java25") if args.java25 else resolve_java_home(
        os.environ.get("JAVA_HOME"), "--java25"
    )
    if java25_home is None or not (java25_home / "bin" / "java").is_file():
        raise BuildError("set --java25 (or JAVA_HOME) to a Java 25 JDK")
    java17 = args.java17 or os.environ.get("JAVA17_HOME")
    java17_exe = java_executable(java17, "--java17")
    if java17_exe is None or not Path(java17_exe).is_file():
        raise BuildError("set --java17 (or JAVA17_HOME) to a Java 17 JDK")

    jar = args.client_jar.expanduser().resolve() if args.client_jar else download(
        CLIENT_URL, work / "inputs" / "client-26.3.jar", CLIENT_SHA256, CLIENT_SIZE
    )
    if not jar.is_file():
        raise BuildError(f"the client JAR does not exist: {jar}")
    if jar.stat().st_size != CLIENT_SIZE or sha256_file(jar) != CLIENT_SHA256:
        raise BuildError(f"{jar} is not the official 26.3 client JAR")
    vineflower = args.vineflower.expanduser().resolve() if args.vineflower else download(
        VINEFLOWER_URL, work / "inputs" / "vineflower-1.12.0.jar", VINEFLOWER_SHA256
    )

    patcher_jar = ensure_patcher_jar(patcher_root, java25_home)
    workspace = ensure_workspace(work, args.u2_repo, args.u2_commit, args.u2_dir)
    decompiled = decompile(jar, vineflower, java17_exe, work, patcher_jar)
    export_26_2_bundle(patcher_root, workspace, work)
    merged, port_report = port_to_263(patcher_root, workspace, decompiled, work, args.resolve)
    report["port"] = {
        "resolve": args.resolve,
        "counts": port_report["counts"],
        "report": str(work / "port-report.json"),
    }
    stage_project(workspace, merged, work)
    check_port_state(work, args.port_bundle)
    if args.port_bundle:
        applied = apply_port_bundle(args.port_bundle, args.port_bundle_sha256, workspace, work)
        report["port_bundle"] = applied
    compile_result = compile_game(workspace, java25_home, work)
    if args.port_bundle:
        # The bundle is the authoritative port; a member merge must not
        # overwrite its files, and the bundle's base hashes require the tree to
        # stay the replay it was made from.
        report["merge_repair"] = "off (the port bundle is authoritative)"
        repairs = []
    else:
        compile_result, repairs = repair_until_stable(
            args.repair_merge,
            compile_result,
            work,
            workspace,
            lambda: compile_game(workspace, java25_home, work),
        )
    report["merge_repairs"] = repairs
    report["compile"] = compile_result
    report["elapsed_seconds"] = round(time.time() - started, 1)

    if compile_failed_without_diagnostics(compile_result):
        raise BuildError(
            "the Gradle compile failed without any javac diagnostics, so this is not the "
            "unfinished-port state; the last log lines are: "
            + " | ".join(compile_result.get("log_tail", []))
        )

    if compile_result["status"] != "compiled":
        report["status"] = "port-not-compiling"
        write_report(work, report)
        print("\n".join(format_compile_digest(compile_result)), flush=True)
        print(f"report: {work / 'build-report.json'}", flush=True)
        return 3

    if args.skip_html:
        report["status"] = "compiled"
        write_report(work, report)
        log("the 26.3 source compiled; --skip-html stopped before packaging")
        return 0

    html = build_html(workspace, java25_home, sounds, output, work)
    report["html"] = {"path": str(html), "bytes": html.stat().st_size}
    report["status"] = "html-built"
    report["elapsed_seconds"] = round(time.time() - started, 1)
    write_report(work, report)
    log(f"wrote {html} ({html.stat().st_size:,} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
