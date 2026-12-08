# Eaglercraft 26.2 patcher — 26.3 client support

This folder is the 26.2-u2 source-reconstruction patcher from the Radicle
`rad:z2BWVCwcwTyoQ2veMJLb1eFpMtJDj` repository, with a 26.3 client profile added.
It is a source checkout, not the shipped Setup JAR: the original release inputs
(`source-patch-bundle.zip`, `project-skeleton-v5.zip`, `resource-overlay.zip`)
are deliberately not in the upstream repository and are still not included here.

## What the 26.3 profile does

`create-dev` now accepts the regular official 26.3 client JAR:

```
https://piston-data.mojang.com/v1/objects/e877b6a07acd633fb3bb475002175cec036e7b87/client.jar
sha1   e877b6a07acd633fb3bb475002175cec036e7b87
sha256 4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d
size   41,483,720
```

The patcher reads `version.json` from the JAR and accepts only the exact 26.2 or
26.3 identity (version, `world_version`, `protocol_version`, `java_version`,
size, SHA-1 and SHA-256). 26.3 decompiles with the same pinned Vineflower 1.12.0
and Java 17 runtime as 26.2.

Because no accepted 26.3 source patch bundle exists yet, a 26.3 run stops after
decompilation and writes a receipt with `"status": "decompiled-source-ready"` and
the measured source baseline. A later run can be pinned to that measurement:

```sh
java -jar patcher/java-cli/build/eaglercraft-26.2-java-cli.jar create-dev \
  --jar /path/to/client-26.3.jar \
  --output /path/to/new-project \
  --vineflower /path/to/vineflower-1.12.0.jar \
  --java17 /path/to/java17/bin/java \
  --expected-baseline-file-count 7301 \
  --expected-baseline-manifest-sha256 1e546ee328faa880ae010416ee8a5293339855dbe0f2e5872e81455549776306
```

That baseline was measured from the official 26.3 JAR on 2026-12-08 with the
pinned decompiler settings. The measurement is recorded, not yet review-accepted
as a release identity.

## GUI

Choose **Source project**, select the official 26.3 client JAR plus Vineflower,
Java 17 and an output folder. The GUI hashes the JAR; when it is the exact 26.3
client it skips the 26.2 source patch bundle, skeleton and resource overlay
together with their hash fields, and runs the same `create-dev` flow. The
receipt records `decompiled-source-ready` and the measured baseline. Standalone
HTML and Isolated Web App remain 26.2-only.

26.2 still requires the accepted patch bundle and keeps its original baseline
and JAR pins. `build-standalone` and `build-iwa` remain 26.2-only because they
need the hash-pinned 26.2 skeleton and resource overlay.

## Rebuilding the 26.2 patch bundle

The public 26.2 workspace contains both trees the bundle was exported from, so
the accepted bundle can be reproduced exactly (SHA-256
`a8433093e9967ab1894ab55c9ffc967d548c23a93921be5aa18b4d539ca595af`):

```sh
python3 patcher/source-patches/export_source_patches.py export \
  --base  /path/to/Eaglercraft-26.2-u2-workspace/source \
  --final /path/to/Eaglercraft-26.2-u2-workspace/game/src/main/java \
  --output /tmp/source-patch \
  --archive /tmp/source-patch-bundle.zip
```

`source/` contains a few non-Java files, so point `--base` at a Java-only copy of
it (the exporter rejects other file types).

## Attempting a 26.2 → 26.3 source port

`tools/port_263.py` replays the accepted 26.2 patch set onto the decompiled 26.3
source as a three-way merge (`git merge-file`): base is vanilla 26.2, theirs is
patched 26.2, ours is vanilla 26.3. Files added by Eaglercraft are copied and
files it deleted are removed. `--map-by-basename` follows Mojang's 26.3 move of
`com.mojang.blaze3d.opengl/vulkan/...` into `com.mojang.renderpearl...` and
rewrites the moved qualified names.

Line merging is the wrong granularity for Java: when both sides edit the same
method, `git merge-file` splices their edits into one body and can leave an
orphaned `else`, a second `}` or duplicated statements. `tools/java_merge.py`
merges whole members instead (fields, methods, nested types, initialisers) and
reports the members both sides changed. `port_263.py --reconcile members` uses
it for every modified file; the build driver uses it only where the line merge
produced text javac cannot parse, so code the line merge got right is left
alone. Nothing in either tool stores Minecraft source; they only move around the
trees they are pointed at.

This is a porting aid, not a supported build. See `PORT-26.3-STATUS.md` for the
measured merge and compile results.

## Applying a finished 26.3 port bundle

The port itself is a release input, not repository content: like the accepted
26.2 bundle it carries Minecraft source text, and `PORT-26.3-STATUS.md` says no
such tree or patch bundle is stored here. `tools/port_bundle_263.py` packages a
port result outside the repository and `build_263.py --port-bundle` applies it
to the staged tree before compiling, pinned by SHA-256.

```sh
# Package the difference between the replayed tree and a ported tree.
python3 "26-3 Patcher/tools/port_bundle_263.py" create \
  --base /tmp/eagler-263/merged-java \
  --final /path/to/ported/game/src/main/java \
  --archive /tmp/port-26.3-bundle.zip

# Build with it. The bundle is verified before the tree is touched.
python3 "26-3 Patcher/tools/build_263.py" --work /tmp/eagler-263 \
  --java17 /path/to/jdk17 --java25 /path/to/jdk25 \
  --port-bundle /tmp/port-26.3-bundle.zip \
  --port-bundle-sha256 <sha256 from create>
```

The bundle is made from the raw replay tree, not from a repaired one: it
records every added or modified Java file with its size, SHA-256 and the base
file's size and SHA-256, plus the deleted paths. `apply` verifies the archive
identity, every payload and the **base tree** before writing anything, so a
bundle made from replay A refuses replay B and cannot half-overwrite a drifted
merge. Writes are per-file atomic, and symlinked destinations are refused.
With `--port-bundle`, the member-merge repair is off: the bundle is
authoritative, so a later repair cannot overwrite ported code. The driver
records the applied bundle's SHA-256 and counts in `build-report.json`, and
refuses to reuse a `--work` for a different bundle.

Workflow 09 accepts the same input: set `port_bundle_url` and
`port_bundle_sha256` on a manual run to download and verify an external bundle
before the build. Without it the workflow behaves as before and still ends red
while the replay is the only source.

## Building the 26.3 client in GitHub Actions

`.github/workflows/09-compile-eagler-263.yml` (Actions → **09 - Compile 26.3
Client**, manual dispatch) runs the whole chain on a runner: official 26.3 JAR →
pinned decompile → 26.2 patch replay → Java 25 compile → TeaVM/Wasm package. It
uploads `eaglercraft-26.3-single.html` once the replayed source compiles; while
the port is unfinished it ends red with the measured compile diagnostics, the
port report and the build logs as artifacts.

`tools/build_263.py` is the same chain for local use:

```sh
python3 "26-3 Patcher/tools/build_263.py" --work /tmp/eagler-263 \
  --java17 /path/to/jdk17 --java25 /path/to/jdk25
```

It exits 0 when the HTML was written (or, with `--skip-html`, once the source
compiles), 3 when the merged source does not compile yet, and 4 when an input,
download or tool step fails. A Gradle run that fails without any javac
diagnostic is treated as a tool failure (4), not as the unfinished-port state.

The pinned 26.3 decompilation has no parse errors, so an unparseable merged file
is the line merge's damage. `cannot find symbol` can come from the merge or from
the decompiler itself, so a file whose 26.2 base and patched versions are
identical is skipped. The driver re-merges exactly the files javac names with
`java_merge.py`, compiles again, and repeats once; a file that still does not
parse after its repair is replaced with the 26.3 source, and a file that parses
is never replaced, because that would delete its Eaglercraft code instead of
repairing it. Each repair is recorded with its trigger (parse or symbol);
`--no-merge-repair` turns the pass off and the workflow exposes it as the
`repair_merge` input. It cannot invent an API that 26.3 removed: what remains is
port work, not merge damage.

On exit 3 it prints the worst files and one error per file to the log before
leaving, so a red Actions run explains itself without the artifact; the build
report keeps the full list. `tools/report_263.py` turns that report into the
single workflow annotation (worst files for 3, failing stage for 4); it is a
separate script so the wording is testable without a runner.

`test_build_263.py` checks the driver's packager patch, report text, error
counting, error sampling, parse-damage detection, the merge repair, the
port-bundle application and the workflow annotation without any Minecraft
inputs; `test_java_merge.py` checks the member merge itself against synthetic
sources; `test_port_bundle_263.py` checks the bundle format and its refusals.

Both the compile and the packaging run use Java 25 bytecode. The Wasm linker in
the pinned 26.2 workspace documents support only through Java 24, so a first
successful 26.3 compile may still need a linker update before the HTML packages.
