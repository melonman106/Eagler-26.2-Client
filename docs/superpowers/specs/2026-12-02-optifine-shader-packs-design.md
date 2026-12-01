# OptiFine shader packs in the VBV client

Status: **proposal, not approved.** Nothing in this document is built yet.

## Intent

The project owner wants to load a normal OptiFine/Iris-style shader pack in the browser game and see it work, with the
real **Complementary Reimagined r5.10** as the first target. Speed is not a concern ("just getting it working"). This
follows the Respackopts work (PR #39), which was step 1 of the same request.

## Goals

* Import a shader pack zip in the page, pick it, change its options, and see the world drawn by the pack's own programs
  (gbuffers, shadow, deferred, composite, final) instead of the vanilla ones.
* Complementary r5.10 as the reference: its programs for the Overworld, Nether and End translate, compile and link in
  WebGL2, and the pack's passes run in the order and with the buffers it asks for.
* Off by default. With shaders off, nothing changes in the game and no pack code runs.
* A failure (a program does not compile, a GL error, a missing feature) switches shaders off for the session and says why.

## Non-goals

* The WebGPU backend. It ships pre-built WGSL for the vanilla pipelines and cannot compile a pack's GLSL at run time.
  Shader packs are offered on the WebGL2 backend only.
* Compute shaders, SSBOs and image load/store. In Complementary these exist only for coloured lighting
  (`shadowcomp`, the voxel images); that feature stays off.
* Distant Horizons and Voxy programs (`dh_*`, `voxy_*`), Iris-only extensions (`image.*`, `bufferObject`), and any
  promise for packs other than Complementary (they are tried, not guaranteed).
* Frame rate. No performance work beyond what is needed to not freeze the tab while programs compile.

## Anti-goals (a failure even if it "works")

* Anything that makes the game less stable with shaders **off**. The Shine bloom and the VBV sun-rays/shadows passes were
  removed in November because post-processing made rendering unstable; this must not repeat that.
* Putting the pack, parts of it, or text copied from it into this repository or the hosted build (see Licence).

## Licence constraint

The pack's licence (Complementary Licence Agreement 1.8, in the zip) allows use of the unmodified pack, forbids
redistributing any part of it that its grants do not cover ("all rights reserved"), and does not count "modifying code of
The Pack" as normal usage. So:

* The pack is **imported by the player at run time** and kept in the browser's storage. It is never added to the repo, to
  `ModsPack/`, or to the build output.
* Tests read the pack from a path given on the command line and are skipped when it is absent. No fixture or snippet from
  the pack is committed.
* VBV never changes the pack's files. It reads the zip as imported and translates the GLSL **in memory**, as other
  loaders do. This is how the design avoids modifying the pack; it is not legal advice.

## What I found

**The pack** (480 files). Every program is one source in `shaders/program/` that is compiled with `#define`s for the stage
and the dimension: the files in `world0/`, `world-1/` and `world1/` are three-line wrappers (`#version 130`, some
`#define`s, `#include "/program/….glsl"`). About 210 sources are `#version 130`; only `shadow.vsh` and `shadowcomp.csh`
(per dimension) are `#version 400/430 compatibility` with ARB extensions. The code uses the compatibility-profile
built-ins (`gl_Vertex`, `gl_Color`, `gl_Normal`, `gl_MultiTexCoord0/1`, `gl_ModelViewMatrix`, `gl_ProjectionMatrix`,
`gl_NormalMatrix`, `gl_TextureMatrix`, `ftransform()`, `gl_FragData[]`, `gl_Fog`), the OptiFine attributes (`mc_Entity`,
`mc_midTexCoord`, `at_tangent`, `at_midBlock`) and about 97 distinct uniforms (matrices, camera, time, weather, biome and
eye flags). Options are `#define`s with `// [value list]` comments plus a large `shaders.properties` (profiles, screens,
sliders, `#if` blocks, per-program blend and alpha test, buffer sizes). It uses up to 20 colour buffers (`colortex0..19`);
a single pass writes up to 5 of them (`RENDERTARGETS: 0,3,6,4,13`). Buffer formats include R11F_G11F_B10F, RGB16F, RGBA16F,
RGB16, RGB8_SNORM, RGBA8_SNORM, R8, RGBA8. Block, entity and item ids come from `block.properties`, `entity.properties`,
`item.properties`; the shaders depend on `mc_Entity` for materials, waving and emission.

**The game.** Rendering is Blaze3D `RenderPipeline`s on two Eagler backends. The WebGL2 backend rewrites the vanilla
`#version 330` shaders to `300 es` at run time (`WebGL2ShaderTranslator`); the WebGPU backend uses pre-built WGSL
(`WGSLShaderPack`). The render pass abstraction already has `colorAttachmentCount` and both backends set up multiple draw
buffers, so multiple render targets are not new. The game's depth buffer is reversed-Z. The generated game source is not in
this repository (the patch scripts work on it at build time), so every hook below is anchored on text that I have only seen
in my emulated copy of it; a patch fails closed if the real source differs.

**Browser limits that matter.** WebGL2 guarantees only 4 draw buffers (browsers usually give 8); RGB16 and the `_SNORM`
formats are probably not colour-renderable in WebGL2 core; GLSL ES 3.00 has no `gl_FragData`, no `texture2D`, no `varying`,
no `#include`, no `noperspective`, no `#extension GL_ARB_*`, and is stricter about implicit conversions.

## Approaches

**A. Replace the programs of the game's own pipelines (recommended).** Translate the pack's GLSL, then where the game builds
programs for its pipelines (terrain, entities, translucent, sky, clouds, weather, hand…), use the pack's matching
`gbuffers_*` program and draw into the pack's own multi-target framebuffer; add a shadow pass from the sun; then run
`deferred`/`composite*`/`final` over the buffers and put the result on the screen. This is what Iris does. It runs the
real pack. Cost: the largest hook surface (where the frame's targets are chosen), and `mc_Entity` and friends need the
chunk mesher to write extra vertex data.

**B. Post-processing only.** Draw the normal frame, rebuild normals from depth, run only the composite chain. Small hook, but
Complementary's composite passes read material, normal and light data that only its `gbuffers_*` programs write, so the
result would not be the pack. It would also reuse the mechanism that was removed as unstable. Rejected.

**C. A separate renderer for the pack** (own canvas or context that redraws the world). Textures and chunk meshes cannot be
shared across contexts, so it would duplicate most of the game. Rejected.

Inside A the main choice is whether to swap programs inside the game's existing pipelines (**A1**, chosen) or to wrap the
draw calls and issue them myself (**A2**). A1 keeps vertex formats, uniforms and draw order as the game has them.

## How it gets made (my calls, to be corrected)

* Pure-Java core for everything that needs no game classes (reader, preprocessor, properties, options, translator, pass
  plan), tested on a plain JVM like the Respackopts core. The game-side hooks are small and gated.
* Pack GLSL is checked in **real WebGL2** (headless Chromium with SwiftShader, as the earlier shader work was) by a harness
  outside the game: compile and link every program of the real pack, then draw a synthetic scene through the pass chain
  and look at the pictures. This is the strongest check available to me and it is still not the game.
* Packs live in browser storage (`vbv/shaderpacks/`) through `ModPlatform.files()`, like imported mods and Respackopts values.
  A **Shaders...** screen (Video Settings) imports a zip, selects a pack and shows its options with the same paged-row widgets
  as the Respackopts screens.
* Unsupported render-target formats are replaced from a table (for example RGB16 and `_SNORM` → RGBA16F or RGBA8) after
  asking the real context what it can render; fewer than 5 draw buffers → shaders refuse to start with a clear message.
* Block ids reach the shader as an extra vertex attribute written by the chunk mesher, mapped through `block.properties`;
  until then `mc_Entity` is a constant ("no material").
* The pack's depth is standard-Z; the pack renders into its own depth buffer with its own matrices, so the game's reversed-Z
  state is overridden only for the pack's passes.
* A debug view that shows any `colortex` full screen, so a screenshot from the game says which stage is wrong.

## Stages

Each stage is its own pull request, checked as stated, and says what it did not check.

| # | Stage | Checked by |
| --- | --- | --- |
| S1 | Reader: zip/folder, `#include` with line mapping, option discovery from `#define … // [list]`, `shaders.properties` (conditionals, profiles, screens, sliders, blend, alpha, buffers, `program.*.enabled`), id maps, `RENDERTARGETS` and buffer formats | plain JVM; real pack via `-D` when present |
| S2 | GLSL 1.30/compat → ES 3.00 translator; built-in and uniform emulation; drop compute programs; compile and link every program in Chromium for the three dimensions, default options and some permutations | headless Chromium WebGL2; a list of programs that still fail, driven to zero for the programs in scope |
| S3 | Pass plan and a stand-alone runner: buffers, formats and fallbacks, clears, flips, scales, blend; the composite/final chain over a synthetic G-buffer | Chromium screenshots of the synthetic scene |
| S4 | Game hook 1: G-buffer for terrain (solid, cutout, translucent) with default attributes, then deferred/composite/final to the screen; start-up checks; auto-off on failure; debug view | compile-checked; **not run in the game** |
| S5 | Shadow pass from the sun, shadow textures bound | as S3 for the maths; hook as S4 |
| S6 | Entities, block entities, hand and items, particles, weather, sky, clouds, lightning, beacon beams | compile-checked; not run |
| S7 | `mc_Entity`, `at_midBlock`, `mc_midTexCoord`, `at_tangent` from the chunk mesher; `block.properties` | pure parts on JVM; mesher patch compile-checked |
| S8 | Shaders screen, import, options, saved choices, docs | compile-checked; screens as for Respackopts |

S1 and S2 touch no game code. Everything from S4 on needs the project owner to run the game (workflow 02 builds it) and report
what they see; I expect several rounds there.

## Risks

* **No in-game run on my side.** From S4 on, correctness is judged by the project owner's screenshots.
* **Compile time.** A pack this size can take many seconds to compile in a browser. Programs are compiled when first needed
  and the tab must not freeze; if that is not enough, parallel compile is added.
* **Hook anchors.** If the real generated source differs from the one I read, a patch refuses and nothing is installed.
* **Complementary changes.** The reference is r5.10 only.
* **Memory.** 20 full-size buffers plus shadow maps are large; the formats table keeps them as small as the pack allows.

## Left to the builder

The exact hook points in the frame graph, the pipeline-to-program table, the uniform list per program, the format table, the
options screen layout, and how translation errors are reported.

## What I need from the project owner

Approval of this plan (or changes), then S1 and S2 can start with no game risk. I will not add the pack to the repo.
