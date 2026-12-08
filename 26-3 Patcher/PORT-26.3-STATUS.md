# 26.3 source status — measured 2026-12-08

This is a lab report, not a release claim. All generated Minecraft source and
patch bundles stayed outside the repository.

## Environment

- Official 26.3 client JAR, SHA-1 `e877b6a07acd633fb3bb475002175cec036e7b87`,
  41,483,720 bytes.
- Pinned Vineflower 1.12.0 (`1dfcfe97…`) on Temurin 17.0.21.1.
- 15 GiB RAM, 4 vCPU, Linux x64. Decompiler heap 8 GiB.

## 1. Patcher accepts the regular 26.3 JAR — PASS

`create-dev` on the official 26.3 JAR completed in **45.82 s** on the first
pinned run; pinned runs vary with host load from 41.24 s to 55.4 s (56.9 s on
the first, unpinned run):

- `"status": "decompiled-source-ready"`
- `"minecraft_version": "26.3"`, `"client_profile": "vanilla-26.3"`
- `"patch_apply_status": "skipped"` (no 26.3 patch bundle exists)
- **7,301** Java files
- baseline manifest SHA-256
  `1e546ee328faa880ae010416ee8a5293339855dbe0f2e5872e81455549776306`

The decompiler log had zero errors or exceptions. The 26.3 client JAR is not
obfuscated and class files are major version 69 (Java 25), which the pinned
decompiler handles.

The JAR identity is checked by exact size, SHA-1 and SHA-256, and `version.json`
must report the pinned 26.3 metadata (`world_version` 5023, `protocol_version`
777, `java_version` 25). A modified JAR is rejected before decompilation.

## 2. 26.2 regression — PASS

The upstream source repository does not ship its release inputs, so the missing
26.2 bundle was rebuilt from the public workspace:

- All 13 public commits of `kingjoeishere/Eaglercraft-26.2-u2-workspace` export
  the same bundle, SHA-256
  `a8433093e9967ab1894ab55c9ffc967d548c23a93921be5aa18b4d539ca595af`
  (94 adds, 577 modifies, 3 deletes).
- `patcher/java-cli/test.sh` with the official 26.2 JAR and that bundle:
  **PASS** — decompile, source patch, tampered JAR/bundle/preimage rejection
  (48 s on the first run, 88 s on the post-restart run).
- `PatcherModeProfileTest`, `BuildMemoryBudgetTest`, `JavaRuntimeContractTest`,
  `WispcraftInjectionTest`, `MusicEpkStagingTest`, `SoundsContractTest`,
  `SingleFileLauncherTest`, `JarProfileTest` and `Gui263CommandTest`: PASS.
- The Swing GUI itself cannot launch in this headless VM (no Fontconfig), so the
  GUI self-test and an actual click-through were not run; its 26.3 command
  assembly is covered by `Gui263CommandTest`.

The published source pins `1d7de4b8…` in `PatchEngine` while its README and the
public workspace use `a8433093…`. The fork accepts both known u2 identities; the
release/JAR input remains the preferred `1d7de4b8…` value.

## 3. 26.2 → 26.3 source port — COMPILES WITH AN EXTERNAL PORT BUNDLE

`tools/port_263.py` replayed the 26.2 Eaglercraft patch set onto the 26.3 source
as a three-way merge; `tools/java_merge.py` provides the member-level merge used
for the repair. The 26.3 renderer moved from `com.mojang.blaze3d.opengl` /
`vulkan` to `com.mojang.renderpearl.*`; `--map-by-basename` follows that move
and rewrites the old qualified names.

| Result | Count |
| --- | --- |
| Clean three-way merges | 6,808 |
| Conflicts resolved to the 26.3 side | 93 |
| 26.2 classes moved to a new 26.3 class | 120 |
| Eaglercraft-added files copied | 94 |
| Eaglercraft-deleted files removed | 3 |
| Modified files with no 26.3 counterpart | 151 |
| Merged output | 7,392 Java files |

A Gradle compile was attempted with the 26.2 platform skeleton, 26.3 library
versions (authlib 10.0.77, brigadier 1.3.11, jtracy 1.14.38, Netty 4.2.16,
JOML 1.10.9) and Temurin 25.

The line merge damaged files in two ways: six did not parse (41 diagnostics:
orphaned `else`/`case`, missing and extra braces), and 51 named a symbol absent
from the merged file but present on the other side (a caller whose declaration
went with 26.3). The build driver re-merges exactly the files javac names, at
Java member granularity, compiles again, and repeats once. A file that still
does not parse after its own repair is replaced with the 26.3 source; a class
with no 26.2 counterpart, or one whose 26.2 sides are identical, is skipped,
because there is nothing for a merge to change.

That two-pass repair reports **230 distinct of 241 diagnostics with no parse
failures**: every remaining error is semantic. It re-merged 40 files at member
granularity, left 54 members those files changed in common with 26.3 to the 26.3
side, and rebound 46 imports. Repairing only parse failures, as the first
version did, measures 314; the missing-symbol pass is worth 84.

Every repaired file keeps the port. A file is replaced with the untouched 26.3
source only if it still *does not parse* after its own repair; a file that parses
but has type errors is left alone, because replacing it would delete the
Eaglercraft code in it rather than repair anything. `Minecraft.java`, which had
been replaced that way in an earlier revision, now keeps its platform loop. Four
files Eaglercraft never touched (`VecDeltaCodec`, `CatSitOnBlockGoal`, `SignText`,
`FossilFeature`) carry decompiler diagnostics of their own; they are skipped,
since merging identical 26.2 sides cannot change them. No file was replaced this
run: all 40 repairs are member merges, so every Eaglercraft hook still present
after the line merge is still present after the repair. Rebinding is recorded (46 imports across the
repaired files, 12 in `Minecraft.java` alone): a repaired file can type-check
against a different class with the same simple name, so the substitution is
listed rather than silent.

| Remaining diagnostic | Count |
| --- | --- |
| `cannot find symbol` | 133 |
| `incompatible types: invalid method reference` | 11 |
| `method does not override ... supertype` | 10 |
| `method does not override or implement a method from a supertype` | 10 |
| `MouseHandler.onMove` no longer applicable | 4 |
| `pipelineLayout` in a static context | 4 |
| `com.mojang.authlib.yggdrasil` package missing | 3 |

**The 26.3 decompilation does not compile on its own either.** The same Gradle
build over the untouched 7,301-file decompile reports 563 distinct of 1,202
diagnostics (427 distinct messages in 301 files), nearly all Vineflower generics
recovery: `ImmutableMap<Object,Object> cannot be converted to
Map<String,String>`, `cannot infer type-variable(s)`, `non-static type variable`.
That is a second, independent blocker: a compiling 26.3 tree needs those
artifacts fixed, or a decompiler configuration that recovers the signatures,
before the port's own errors are the only thing left.

The biggest semantic groups in the merged tree:

1. **Missing symbols (220).** 26.2 hooks calling methods and fields 26.3 renamed
   or removed, plus Eaglercraft's pack and mod layers.
2. **Pack resources refactor.** `PackResources` / `VanillaPackResources`
   changed; `EaglerEPKPackResources` and `EaglerModPackResources` use the old
   constructor and `ResourceOutput` location.
3. **Overrides and method references** that no longer match 26.3 signatures
   (`MouseHandler.onMove`, `DebugScreenOverlay.extractLines`,
   `SectionRenderDispatcher` visibility).
4. **Authlib 10 package move** (`com.mojang.authlib.yggdrasil`), 3 errors.

This confirms the merge is a useful starting point but not a working 26.3 build.
Of the 151 unmapped files, 76 are 26.3 worldgen/levelgen refactors, 14 are loot,
29 are other game code and 10 are `package-info`; those 26.2 changes are largely
unrelated to the client platform. The platform-relevant remainder is 16 renderer
and 6 client files. The renderer basename map is what recovered the large
majority of the 26.3 platform patch.

## 4. Port result — PASS with the external bundle

The replay alone does not compile, but a finished port does. A ported tree was
produced in the lab workspace (hand porting of the 26.3 API changes on top of
the replay), and it was packaged as an **external** port bundle, because a
source patch set cannot be stored in this repository (see *What is not
included*):

- `tools/port_bundle_263.py create` from the **raw replay tree** (not a repaired
  one) to the ported tree: **783 added/modified files**, 0 deletions, archive
  SHA-256
  `693c9ee16fe8744bf4ef882a8aeed1ec6ccc57a2fbd1460ac225adc838e9009d`.
- A **fresh** pipeline run (new pinned 26.2 clone, new official-26.3
  decompile, new replay, `--port-bundle` with the pinned SHA-256, Temurin 25,
  `--skip-html`) ended `"status": "compiled"`, `raw_errors: 0`,
  `unique_errors: 0`, exit 0. The driver applied the bundle before compiling
  (783 files, 0 removed, SHA-256 `693c9ee1…`) and kept the member-merge repair
  off.
- A forced full recompile of that staged tree (`gradlew :game:compileJava
  --rerun-tasks`) also finished `BUILD SUCCESSFUL`, 0 `error:` lines, so the
  result is not a Gradle build-cache artifact.
- What the port changes: 26.3 pack-resource API (`PackResources` /
  `AbstractPackMetadataResources` / `Pack.ResourcesSupplier`), authlib 10
  services, `MouseHandler.onMove`, `SectionRenderDispatcher` mesh-worker
  dispatch, ModelManager's single `MaterialBaker`, the decompiler's generic
  witnesses and the 26.3 renderer's renamed members.

The bundle itself is a release input and is **not** committed; the lab run
keeps it untracked at `.artifacts/port-26.3-bundle.zip`, and
`build_263.py --port-bundle <zip> --port-bundle-sha256 <hex>` reproduces the
compiled tree from a fresh workspace.

Packaging was attempted once with the bundle. The game tree compiled with 0
diagnostics, then the standalone step failed in the 26.2 `platform-teavm`
skeleton: 193 diagnostics, mostly `com.mojang.blaze3d.shaders` / `textures` /
`systems` and `GpuBufferSlice` symbols that 26.3 moved into
`com.mojang.renderpearl.*` (exit 4, no HTML). The platform layer needs the same
renderpearl rename before the client can package; that is port work on the 26.2
skeleton, separate from the game compile. The driver now passes the Java 25
`JAVA_HOME` to the packager's Gradle link, because the first attempt failed with
`JAVA_HOME is not set and no 'java' command could be found in your PATH`.

`tools/test_port_bundle_263.py` covers the bundle format (deterministic
creation, round-trip apply, pinned-digest enforcement, digest-mismatch rollback
and path-traversal refusal) without Minecraft inputs.

## What is not included

- No Minecraft `.java`, `.class`, client JAR, source patch bundle, resource
  overlay or project skeleton is stored in this repository. That includes the
  finished 26.3 port bundle from §4: it stays outside the repository and is
  passed to `build_263.py --port-bundle`.
- The Setup JAR's release inputs (`source-patch-bundle.zip`,
  `project-skeleton-v5.zip`, `resource-overlay-normal.zip`) are still required
  for a playable 26.2 build and are not redistributed.

## Reproduce

See `README-26.3.md` for the 26.3 command, the baseline pin, the 26.2 bundle
export and the port tool invocation.
