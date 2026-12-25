# OptiFine shader packs

> **Status: in progress. The game side is written but has never been run in the game.** Eight stages exist: S1 (the pack reader), S2
> (the GLSL translator), S3 (the pass plan and a stand-alone test runner), S4a (the in-page runtime and the terrain feed), S4b (the
> hook in the game's renderer, a Shader Packs screen and the glue between them), S5 (the shadow pass), S6a (the pack's own sky) and S7a (the terrain's normals), then a fix for a fuzzy picture (the previous-frame camera). S1 to S4a
> are covered by tests that run without the game, S2 to S4a also in a headless browser. S4b, S5, S6a and S7a are checked by compiling them against the game's real
> source, by applying their patch to the generated game, by plain-JVM tests of the parts that need no game classes, and by running their
> page side in a headless browser. **Nothing has been seen in the running game**, so whether a pack actually shows up there is not known yet.

The goal is to load a normal OptiFine/Iris-style shader pack, with **Complementary Reimagined r5.10** as the reference, on the
WebGL2 backend. The stages are S1 reader, S2 GLSL translator, S3 pass plan and runner, S4 first game hook (S4a runtime and
terrain feed, S4b the Java side and the patch), S5 shadow pass (built, below), S6 the rest of the picture (S6a the pack's own sky is built, below; entities, the hand, particles,
weather and clouds follow as S6b onwards), S7 normals and block ids for the terrain (S7a the normals is built, below; the block ids, `at_midBlock`
and friends are S7b), S8 screens. This page describes what is built.

## Licence: the pack stays out of the repository

Complementary's licence allows use of the unmodified pack and reserves redistribution. So a shader pack is never added to
this repository, to `ModsPack/` or to the build output. The player imports it in the page and it is kept in the browser's
storage. VBV reads the zip as it was imported and changes nothing in it; any rewriting (options, GLSL translation) happens in
memory. Tests that want a real pack take it from a path and are skipped without one; no text from a pack is stored here.
(This is how the project avoids modifying the pack; it is not legal advice.)

## S1: the reader

Everything is in `VBV/src/main/java/com/melonman106/vbvclient/shaderpack/` and uses no game classes and no libraries, so it
runs on a plain JVM.

| Class | What it does |
| --- | --- |
| `ZipPack` | Reads a pack `.zip` in memory (64 MiB zip, 20,000 files, 16 MiB a file, 128 MiB in all) and keeps the files of its `shaders/` folder, also when the zip holds one top-level folder. Unsafe paths are skipped. |
| `PackSource` | The files by path relative to `shaders/`. |
| `CondExpr`, `Conditionals` | The `#if` expression language of C (integers, `defined`, `?:`, shifts, bit and logic operators, macros read as expressions; a decimal number or a macro with arguments is an error, never a guess) and the conditional lines `#if #ifdef #ifndef #elif #else #endif #define #undef`. |
| `ShaderIncludes` | Expands `#include "/path"` (from `shaders/`) and `#include "path"` (next to the file), with a source map from expanded lines back to file and line, a depth limit of 16 and a size limit. Missing files and cycles are reported. |
| `ShaderOptions` | Finds the options in the pack's source: `#define X` / `//#define X` switches, `#define X value // [list]` choices, `const` settings with a list (without one, a constant becomes an option when a profile, screen or slider names it). Holds the player's choices, saves only differences, applies profiles, tells which profile matches ("custom" otherwise), and **puts the choices into the lines that declare the options** (`applyToSource`). |
| `ShaderProperties` | `shaders.properties` and the other properties files: continuation lines, conditionals with the options' macros, `profile.*`, `screen*`, `sliders` read without the option macros (as the OptiFine documentation says), option values put into other values, and typed readers for blend, alpha test, scale, buffer size, flip and `program.*.enabled` expressions. Every other key stays available. |
| `IdMaps` | `block.properties`, `item.properties`, `entity.properties`: id to names with `property=value` filters. |
| `ProgramLookup` | Which files make up a program in a dimension folder (`world0`, `world-1`, `world1`, and any named by `dimension.properties`), with the fallback table from the OptiFine documentation. |
| `ProgramInfo` | `RENDERTARGETS` / `DRAWBUFFERS` and the `const` settings (buffer formats, clear flags, shadow settings) of a fragment shader, for the conditionals in effect. |
| `ShaderLang` | The pack's `lang/en_US.lang` texts for options, values, screens and profiles. |
| `ShaderPack` | The facade: load a zip, ask for options, properties, id lists and programs, and `audit()` the pack's own settings. |

Decisions made here that the documentation does not settle, so they can be corrected:

* `MC_VERSION` is `260200` for 26.2 (larger than any 1.x number); `MC_GL_VERSION` and `MC_GLSL_VERSION` are 330 (WebGL2 is
  GLSL ES 3.00; shader sources will see more macros in S2). The client does not define `IS_IRIS` or `IRIS_FEATURE_*`: the
  pack is told it runs on OptiFine.
* An option's default that is missing from its list is added at the front. A bare `#define NAME` right after `#ifndef NAME`
  is an include guard, not a switch. The first declaration of an option wins; a later one that disagrees locks the option
  at its default and is reported.
* A repeated key in a properties file is the last one, as for any Java properties file.
* In a profile, `OPTION:value` and `OPTION=value` both work (Complementary writes the second).

Not in S1: translating the GLSL, running anything, custom uniform expressions (`uniform.*`, `variable.*` are only counted),
compute/image/SSBO settings, the screens. Those are later stages.

## S2: the GLSL translator

A pack's shaders are written for desktop OpenGL (GLSL 1.30 with the old "compatibility" names). The browser compiles GLSL ES
3.00, which is stricter. `GlslTranslator` turns one program's text into ES 3.00, in memory, and `shaderpack/glsl/` holds the
parts it uses. Still no game classes and no libraries.

The steps, in order:

1. **Preprocess** (`Preproc`). The C preprocessor runs here, not in the graphics driver, with the loader's macros defined
   (`MC_VERSION`, `MC_RENDER_STAGE_*`, ...). `#include` was already expanded by S1. After this every `#if` is settled, every
   macro is expanded and every comment is gone. (ES also refuses an undefined name in `#if`, where desktop GLSL reads it as 0.)
2. **Rename** (inside `GlslTranslator`). `texture2D` becomes `texture`, `texture2DLod` becomes `textureLod`, and so on;
   `gl_Vertex`, `gl_Color`, `gl_Normal`, `gl_MultiTexCoord0/1`, `gl_ModelViewMatrix`, `gl_ProjectionMatrix`, `gl_NormalMatrix`,
   `gl_TextureMatrix`, `gl_Fog` become `vbv_*` attributes and uniforms that the header declares (only the ones used);
   `gl_ModelViewProjectionMatrix` becomes the product of the two; `ftransform()` a small helper; `gl_FragData[n]` and
   `gl_FragColor` declared outputs; `attribute`/`varying` become `in`/`out`; `noperspective` is dropped; names that ES keeps
   for itself (`input`, `output`, `sample`, `filter`, `common`, ...) get a `vbv_r_` prefix; helper functions stand in for
   `modf`, `packUnorm4x8`, `unpackUnorm4x8`, `packSnorm4x8`, `unpackSnorm4x8` and `shadow2D`. The Iris-style names
   `modelViewMatrix`, `projectionMatrix`, `vaPosition` and `vaNormal` (Complementary's line shader uses them) are mapped to the
   same attributes and uniforms, but only when the pack does not declare them itself.
3. **Fix the types** (`Fixer`). ES never converts an `int` to a `float` by itself; desktop GLSL does, and the pack relies on it
   in many places (`texture2DLod(tex, uv, 0)`, `float x = 1;`, `mod(worldDay, 100)`, `a * 2` with a float `a`). `Fixer` reads the
   code (declarations, expressions, function calls with overloads, structs, arrays, the built-in function table in
   `Builtins`), works out the type of every expression, and writes the conversion where the old language made one: an integer
   literal becomes `1.0`, anything else gets `float(...)` or `vec3(...)` around it. Where it cannot tell a type it changes
   nothing. It also takes the initial values off `uniform`s (ES has none; `Result.uniformDefaults` keeps them so the game can
   set them) and moves global variable initialisers that are not constants (`float a = someUniform * 2.0;`) into a function
   `vbv_initGlobals()` that `main` calls first. The output has `#line` directives, so a driver message points at a line of the
   expanded pack text, and `GlslTranslator.Result.describe(string, line)` turns that into `file:line` of the pack.
4. **Header**. `#version 300 es`, precision statements, and the declarations steps 2 and 3 need.

What the game has to provide to the translated shaders (used in S4): the attributes `vbv_Vertex`, `vbv_Color`, `vbv_Normal`,
`vbv_MultiTexCoord0`, `vbv_MultiTexCoord1`; the uniforms `vbv_ModelViewMatrix`, `vbv_ProjectionMatrix` (and `...Inverse`),
`vbv_NormalMatrix`, `vbv_TextureMatrix[8]`, `vbv_Fog`; the pack's own attributes (`mc_Entity`, `mc_midTexCoord`, `at_tangent`,
`at_midBlock`) by name; the fragment outputs `vbv_FragData0..n` at locations 0..n; and the uniform defaults from the result.
`Result.builtins` and `Result.outputs` say which of these a given shader uses.

Decisions and limits, so they can be corrected:

* The render stage numbers (`MC_RENDER_STAGE_*`, 0..23 in the order the OptiFine page lists them, plus `TERRAIN_CUTOUT_MIPPED`)
  are this project's own: the documentation gives names, not numbers, and packs only compare them for equality.
* `noperspective` is removed because ES has no such qualifier, so those inputs are interpolated with perspective correction.
  Complementary uses it 18 times; whether any of them looks different is not known.
* `__VERSION__` is defined as 130. `GL_ES` is not defined, `IS_IRIS` is not defined, `MC_OS_MAC` is defined (WebGL2 has no image load/store and no compute shaders, the same limit as macOS' OpenGL, and packs test that macro to switch such features off); `MC_GL_VENDOR_*` says "other".
* Not translated: geometry shaders, compute shaders (Complementary's coloured lighting `shadowcomp`), `#` and `##` in macros
  (reported), a dynamic `gl_FragData[i]` (reported), desktop-only built-ins with no ES form (reported as "no replacement").
  The programs `dh_*` (Distant Horizons), `voxy_*` and `clrwl_*` (Create/Colorwheel) are skipped by the tools in this stage.
* A global array whose initialiser is not a constant is assigned in `vbv_initGlobals()`; the ES 3.00 rules allow array
  assignment, but no pack tested here needed it.
* Fragment shaders can write up to five outputs (`RENDERTARGETS: 0,3,6,4,13` in some programs); WebGL2 only promises four
  draw buffers, browsers give eight. The most samplers any program uses is 15 (WebGL2 promises 16 in a fragment shader) and the
  most fragment inputs about 10 slots (it promises 15). S3 has to deal with the outputs.

### How it is checked

* `bash VBV/test/run-shaderpack-core-tests.sh` also runs `GlslTranslatorTests`: the preprocessor, each kind of conversion, the
  global initialisers, the line numbers after edits, each rename, the macros, the reported problems, and the demo pack
  (`VBV/examples/shaderpacks/vbv_demo_shaders`, written for this project, small, with the things the translator must fix
  on purpose). With `SHADERPACK_ZIP=...` every program of the real pack is translated too: it must translate without problems
  and with no name the type reader does not know.
* `bash VBV/test/run-shaderpack-gl-check.sh` translates the demo pack (or `SHADERPACK_ZIP=...`) and **compiles and links every
  program in headless Chromium (WebGL2)**, reporting errors with the pack file and line. `VARIANTS=default,profiles,sweep,random:1:25:40`
  adds more option combinations (`sweep`: each option at each other value, `DUMP_ARGS=--screens-only` for only the options on a
  settings screen; `random:SEED:COUNT:REPS`). It needs Playwright for
  Python with Chromium, so workflow 07 runs it only for the demo pack.

Against Complementary Reimagined r5.10, with Chromium's WebGL2 (SwiftShader through ANGLE):

* 87 programs (the three dimension folders, without `dh_*`, `voxy_*`, `clrwl_*`, compute and the two switched off by
  `shaders.properties`) compile and link with the default options.
* 7,356 distinct translated programs compile and link, with no error and no translator problem: the default options, the eight
  profiles, and every option that is on one of the pack's settings screens (and that some program mentions) set to its other
  values (all of them, or the first, middle and last when there are more than four): `VARIANTS=default,profiles,sweep DUMP_ARGS=--screens-only`.
* Run without `--screens-only`, the sweep also turns off switches that the pack's own wrapper files define and that are on no
  screen (`FRAGMENT_SHADER`, `VERTEX_SHADER`, `END`, `COMPOSITE`, `GBUFFERS_TERRAIN`, `GBUFFERS_LIGHTNING`) or that the pack
  derives inside an `#if` (`LIGHTSHAFTS_ACTIVE`, `CLOUDS_REIMAGINED`). 201 programs fail with those, because the pack itself
  then has no `main`, or uses names it only declares under that macro. That is the pack's own text and not a translator
  fault, but the options reader lists these as options. The options screen only shows options named by the pack's screens, sliders
  or profiles, so these internal macros are not exposed.

**That says the browser's shader compiler accepts the translated code. It does not say a program draws anything, that it
draws the right thing, or that a GPU driver behaves like the one used.** Nothing has been run in the game.

## S3: the pass plan and a stand-alone runner

S3 answers "what does the pack ask the renderer to do, and does that chain actually run?" without touching the game.

### The pass plan (`shaderpack/plan/`, plain Java)

`PassPlanner.plan(pack, "world0", caps)` reads the pack's files (and, through S2, its programs) and returns a `PassPlan`:

* **Buffers** (`colortexN`): the format the pack asked for, the format used on this context, what a substitute loses, whether the
  buffer is cleared each frame and to what, mipmaps, size. WebGL2 renders to few formats (`BufferFormat`, `Caps`): `RGBA16F`,
  `R11F_G11F_B10F` and friends need `EXT_color_buffer_float`, and `RGB16F` `EXT_color_buffer_half_float`. `*_SNORM`
  and 16-bit normalised formats are not renderable at all, so a half-float buffer takes their place; every chain ends in `RGBA8`.
  Integer formats are reported as unsupported and replaced by `RGBA8`.
* **Passes**, in the order of a frame: `begin*`/`prepare*`, `shadow`, the `gbuffers_*` programs (a program with no file of its
  own uses its fallback, and says so), `deferred*`, `composite*`, `final`. For each: the buffers it writes (the **last**
  `RENDERTARGETS`/`DRAWBUFFERS` comment in the program wins, and `RENDERTARGETS` beats `DRAWBUFFERS`), the outputs it writes, the
  buffers it reads, the other samplers it uses, where mipmaps are needed first, `scale.*`, `flip.*`, `blend.*`, `alphaTest.*`, the
  textures the pack binds (`texture.noise`, `texture.STAGE.NAME`, `customTexture.NAME`), the uniforms it declares and which of
  them nobody supplies. Programs that are disabled, have no vertex shader (reported), or belong to Distant Horizons / Voxy /
  Colorwheel (`dh_*`, `voxy_*`, `clrwl_*`) or compute shaders are left out.
* **Custom uniforms** (`uniform.float.NAME = expression`, `variable.*`), the `const` settings of the programs
  (`shadowMapResolution`, `sunPathRotation`, ...), and the whole-pack switches in `shaders.properties` the renderer reads.
* **Problems and notes**: an output beyond the draw buffers, more draw buffers than the context has, a sampler nothing
  provides, an unreadable flip or size, a substituted format.
* **Output clamps** (`OutputClamp`). A normalised buffer clamps what is written (to -1..1 or 0..1) and stores NaN as 0; a
  half-float buffer standing in for it does neither. Complementary writes `sqrt(x)` of a value that can be slightly negative
  into an `RGBA8_SNORM` buffer and reads the result as a factor, and with the half-float substitute the NaN got through into the
  picture. So the plan gives each pass `clamped` (output to lower bound) and `fragmentText`: the program with a new `main` that
  calls the old one (renamed `vbv_main`) and then clamps those outputs. Limit: a driver that assumes no NaNs can compile `isnan` to
  "false"; ordinary out-of-range values are still clamped.

The plan for Complementary Reimagined r5.10 in the overworld (`world0`), default options, a browser with the float extensions:
32 passes, 14 buffers (numbers 0 to 19, with gaps), no problems. The only uniform with no source is `velocity`, which no
active code uses with the default options (the runtime now supplies it as `(0, 0, 0)`). One pass writes five buffers (`gbuffers_entities_translucent`); WebGL2 promises four, browsers give eight.
`composite4` is drawn at 0.4 scale; `deferred1` has its own texture bound to `colortex3`. 15 samplers is the most one program uses.

### The runner (`VBV/test/shaderpack_runner/`, `shaderpack_scene.py`, `run-shaderpack-scene.sh`)

`PackBundle` (plain Java in `shaderpack/`, no library; the test tool `ShaderPackBundle` is a command line around it) writes the plan
as JSON: the buffers, every translated program (with the file/line map for error messages), the pack's textures, the custom
uniforms, settings, constants and the block ids from `block.properties`. `runner.js` loads that in headless Chromium (WebGL2,
software rendering) and runs frames through the runtime of S4a (below), in this order:

1. clear the buffers that are cleared; 2. the shadow pass over the test world (opaque, copy of the depth for `shadowtex1`, then
translucent); 3. `begin`/`prepare`; 4. the `gbuffers_*` programs over the world (sky dome and stars, sun and moon, terrain,
one box as an entity, then a copy of the depth as `depthtex1`, then water and glass); 5. `deferred*`; 6. `composite*`, each
reading the "main" texture of every buffer and writing the other one, swapped afterwards; 7. `final` into a picture.

The **test world** (`scene.js`) is built from arithmetic only, so no game or pack asset is involved: 40 x 32 x 40 blocks of
terrain with a pond, four trees, a hut with a glowstone and a sea lantern in it, gold/iron/netherrack/lava blocks and a glass
block, a sky dome with stars, a sun and a moon, one box for a mob. The vertices carry what the game will have to send: camera-relative
positions, colour (with the ambient occlusion in the alpha when the pack sets `separateAo`), normals, texture and light-map
coordinates, `mc_Entity` (the block id from `block.properties`), `mc_midTexCoord`, `at_tangent`, `at_midBlock`. The runner supplies the
uniforms of the catalogue (matrices, camera, sun and moon from the world time, sky and fog colours, `frameCounter`, ...), the custom
uniforms (a small evaluator for the expression language in `expr.js`), the pack's `uniform` initial values, and the `vbv_*` matrices
and fog the translated programs expect. (Since S4a those parts live in the runtime, which the game loads too; the runner keeps
only the test world and the pictures.)

```
bash VBV/test/run-shaderpack-scene.sh                                   # the demo pack, pictures in a temporary folder
SHADERPACK_ZIP=/path/pack.zip OUT=/some/folder bash VBV/test/run-shaderpack-scene.sh
SCENE_ARGS="--time 13000 --frames 3 --width 960 --height 540 --strips 4" ...   # also --camera, --target, --only, --snap, --probe, --no-float, --game
```

It saves `final.png` and every colour buffer as a PNG plus `report.json` (per pass: the geometry drawn, framebuffer status, GL errors,
uniforms with no value, samplers it had to leave blank; per buffer: format used and value ranges, NaN and infinity counts), and exits 1 when a
program does not compile or link, a framebuffer is incomplete, a GL error happens, a colour buffer holds NaN or infinity, a planned
pass is never drawn, or the final picture is empty or one flat colour. Workflow 07 runs it for the demo pack.

### What was run, and what it shows

On Chromium's WebGL2 through SwiftShader (software), Complementary Reimagined r5.10, `world0`, default options:

* All 32 programs compile and link, every framebuffer is complete, no GL error, no NaN or infinity in any buffer (after the clamp above).
* At world times 6000, 13000 and 18000, with 1 to 3 frames, from several camera positions, and with the float extensions switched
  off (`--no-float`: the buffers fall back to `RGBA8`/`RGB8`/`R8`), the pictures are coherent: lit terrain with soft shadows, sky, a
  dim dusk and night with the lamps lighting the hut, water that is pale seen across the pond and blue seen from above.
* Without the clamp, `colortex4` held NaN in about half of the pixels and the final picture differed around some blocks.

**This says the chain runs and draws something plausible in a browser on a software renderer. It does not say it looks like the
pack in the game, that it is fast, or that it works on a GPU driver; the original renderer's choices below are partly guesses.**
The pictures of the real pack are not stored here (the licence note above).

### Guesses that have not been checked against OptiFine or Iris

These are read from documentation and memory, and the runner follows them. They are the first thing to look at if a picture is wrong.

* Clear colours: `colortex0` is cleared to the fog colour, `colortex1` to white, the others to 0, unless `colortexNClearColor` says
  otherwise; `colortexNClear = false` keeps the previous contents. Shadow colour textures clear to white, shadow depth to 1.
* A composite pass reads the "main" texture of each buffer and writes the other; after the pass they swap, unless
  `flip.PROGRAM.BUFFER = false`. No pack tested here sets `flip`; what an explicit `false` does in the original is not known.
* `depthtex0` is the depth with translucent things, `depthtex1` without them, `depthtex2` without them and the hand (the test
  world has no hand, so it equals `depthtex1`).
* `size.buffer.colortexN`: numbers with a decimal point are fractions of the screen, whole numbers are pixels. Complementary's
  lines for it are inactive in the default options, so this is untested.
* Colour buffers use linear filtering and clamping; depth textures nearest; a shadow texture compares only where the program
  declares `sampler2DShadow` (and filters linearly when the pack sets `shadowHardwareFiltering`); `noisetex` and pack textures
  repeat with linear filtering.
* An output a program does not write is switched off (`NONE`), so the buffer keeps its contents.
* The default blend of the sun/moon is `SRC_ALPHA, ONE`, of the translucent layer `SRC_ALPHA, ONE_MINUS_SRC_ALPHA`; the pack's
  `blend.*` lines replace them. Per-buffer blends need `OES_draw_buffers_indexed` (Chromium has it; otherwise they are ignored with a note).
* The sun path: `sunPathRotation` tilts the path around the east-west axis; `sunAngle`/`shadowAngle` from the world time as OptiFine
  documents them; sky and fog colours are simple blends of the vanilla day and night colours; `eyeBrightness` is (0, 240) (outdoors).
  `isEyeInWater` comes from the camera's fluid state (0 air, 1 water), and when the camera is in water the pack draws the
  terrain and the `gbuffers_water` layer, so it can tint, fog or refract the water it renders.

### What S3 does not cover

Entities with real data, the hand, particles, weather, clouds, the end and nether sky programs, compute shaders, geometry
shaders, and any pack other than the demo pack and Complementary. Frame times from this runner say nothing about speed. The
runner draws what the plan says; whether the game's own renderer can follow the same plan, with the real chunk meshes, is S4b.

### How it is checked

* `bash VBV/test/run-shaderpack-core-tests.sh` also runs `PassPlanTests`: formats and fallbacks, the sampler and uniform catalogue, the
  clamp wrapper, a made-up pack for the order of passes, last-directive-wins draw buffers, reads, flips, scales, blends, textures,
  custom uniforms and problems, a context with four draw buffers, bad settings, the demo pack, and (with `SHADERPACK_ZIP=...`) the
  real pack in all three dimensions. About 620 checks with the real pack.
* `bash VBV/test/run-shaderpack-scene.sh` runs the scene in Chromium as above (needs Playwright for Python; workflow 07 runs it for
  the demo pack).
* While writing this, a bug in S1 showed up: when a program had two `DRAWBUFFERS` comments the first was used; the pack means the
  last (Complementary's `gbuffers_terrain` and `composite` had too few draw buffers). `ProgramInfo` now uses the last, with tests.

## S4a: the runtime and the terrain feed

S4 is "the game draws the world through the pack". Half of that needs no game: the part that runs the pass plan over WebGL2 and
the part that knows the game's chunk vertices can be written, run and checked in a browser. That is S4a. The part that reaches into the
game's renderer (S4b) calls these files and is compile-checked only.

Four scripts in `VBV/patch/resources/assets/vbvclient/shaderpack/` (copied into the game's resources by the patch, loaded in the page;
each is a strict script that adds to `globalThis.VbvPack`):

* `math.js`, `expr.js`: matrices and vectors, and the evaluator of the pack's custom-uniform language (moved here from the test folder).
* `runtime.js`, `VbvPack.createRuntime(gl, bundle, options)`: makes the buffers the plan asks for (the first format of each chain the
  context can render to), the depth copies for `depthtex0/1/2`, the shadow maps and the pack's textures; compiles the programs; evaluates
  the custom uniforms and fills the catalogue's uniforms from `setFrame(state)`; and runs the steps of a frame: `beginFrame`,
  `drawShadow` (or `clearShadow`), `runPrepare`, `drawGeometry(program, items, options)`, `runPost` (deferred, composite, final). It
  does not know where geometry comes from: an *item* is `{draw(ctx)}` and `ctx.setModelView(matrix)` sets the per-draw matrices. It sets
  `vbv_alphaRef` for each geometry pass, reads the block atlas and the light map through its own sampler objects (the game's sampler state
  is not relied on), compiles programs a few at a time (`compileStep`, with `KHR_parallel_shader_compile` when the browser has it, so the
  first frames do not freeze), and follows a changed window size (`resize`). It changes GL state freely; a caller that shares the
  context has to forget what it believed about that state afterwards.
* `game.js`, `VbvPack.createGame(runtime)`: the game's side. `render(frame, table)` takes the camera and time, the atlas and light map
  textures, the game's own projection, and a **draw table** of the terrain the game has ready: one entry per section and layer, with
  its buffer handles, vertex and index offsets, index type and the section origin relative to the camera (the exact layout is in the
  file's header). It draws solid, then cutout, then (after a copy of the depth) translucent terrain through `gbuffers_terrain` and
  `gbuffers_water`, runs deferred, composite and final, and puts the picture into the game's main target. The game's chunk vertex is
  28 bytes (position, colour, texture coordinates, light); WebGL2 has no base-vertex draw, so the vertex pointers are moved instead.
  The depth is converted from the pack's own standard projection to the game's reversed one in the compose pass, so that what the
  game draws afterwards (entities, particles, the hand, the interface) is correctly in front of or behind the terrain. Where the pack
  drew no terrain the game's own picture (its sky) is left alone. `debug: 'colortexN' | 'depth'` shows a buffer instead.

**Alpha test.** A pack's fragment shader does not discard cut-out texels; the original renderer does that with a fixed-function alpha
test. `AlphaTestInject` renames the pack's `main` in the terrain and water programs (any `GBUFFER` pass writing buffer 0) to
`vbv_alpha_main` and adds a `main` that calls it and discards when `vbv_FragData0.a < vbv_alphaRef`. The reference is the pack's own
`alphaTest.PROGRAM` line when it has one, else 0 for solid, 0.5 for cutout and 0.1 for translucent terrain (guesses). The clamp of S3 wraps this.

**What the game-like test mode does.** `SCENE_ARGS="--game"` (below) takes the test world, cuts it into 16-block sections, packs the
sections as 28-byte vertices with 16-bit and 32-bit indices, some in shared buffers with base vertex and index offsets and some in
buffers of their own, and hands them to `game.js` the way the game will, with the game's projection (near and far swapped) and a
stand-in for the main target (cleared to a sky colour, depth cleared to 0, as the game does). It then checks, with a program of its own:

* the main target holds exactly the pack's final picture wherever the pack drew terrain, and is untouched elsewhere;
* a plane drawn afterwards at a fixed distance with the game's projection and depth test (greater or equal) shows exactly where the
  terrain is farther than the plane and is hidden where it is nearer, which proves the depth conversion.

Against Complementary r5.10 and the demo pack, 28 sections, 480 x 270: no pixel of the 62,000 terrain pixels differs from the pack's
picture, no sky pixel changes, and 0 of about 126,000 tested pixels disagree about the plane. The programs compile over about 30 calls with an
8 ms budget on the software renderer (the demo pack over 2); the pack's own textures, 14 buffers and 32 passes run as in the plain runner.
The software renderer does not offer `KHR_parallel_shader_compile`, so the path that uses it has not been run, only the one-program-at-a-time path.
With the alpha references at 0 the refactored runner gives the same pictures as the S3 runner, bit for bit, for both packs.

**What S4a does not do, and what is wrong with it on purpose.** There is no shadow pass in S4a (the maps are cleared, so nothing is in
shadow; S5, below, adds it). Normals are a constant pointing up (S7a, below, works them out) and `mc_Entity`, `mc_midTexCoord`, `at_tangent` and `at_midBlock` are zero until the
chunk mesher supplies them (S7); a pack that treats blocks differently by id (foliage, water, emissive blocks) draws them all alike.
Entities, the hand, particles, weather, clouds and the sky are the game's own, drawn on top (S6a, below, then makes the sky the pack's). `depthtex1` (no translucent terrain) is
what the game's later draws are tested against, so an entity under water is visible but not tinted. The runtime does not know the
game; the Java side that feeds it is S4b, below.

### How S4a is checked

* `bash VBV/test/run-shaderpack-core-tests.sh`: `PassPlanTests` has the alpha test wrapper (what it renames, when it refuses, that only
  terrain and water programs get it); `PackBundleTests` reads the JSON back with a small parser of its own: strings with quotes,
  backslashes, line breaks and control characters survive, the document says what the plan says, the pack's texture bytes survive,
  only the block ids asked for are listed.
* `bash VBV/test/run-shaderpack-scene.sh` (the plain runner, as before) and with `SCENE_ARGS="--game"` (the game-like mode with the colour
  and depth checks; `--probe-distance`, `--debug-view colortex3` and the other options work too). Workflow 07 runs both for the demo pack.
  With a real pack, give `SHADERPACK_ZIP`; it is skipped in CI because the pack is never stored here.
* The runner now runs the same `runtime.js` the game loads, so a change to it is seen by both.

## S4b: the game hook (compiled and tested, never run in the game)

S4b is what makes the game call S4a. It is small on purpose: the game's code gets a handful of one-line calls and everything else
lives in VBV's own classes.

**The patch** (`VBV/patch/patch_shaderpack_hooks.py`, run after `patch_perf_hooks.py`; every anchor must match exactly once or the build
stops before anything is written):

* `LevelRenderer.prepareChunkRenders`: a call at the start (a new frame's draw list) and one after each `draws.add(...)` that reports the
  draw (layer, vertex and index buffer, first index, count, base vertex, vertex size, section corner) to `VBVShaderPackFeed`.
* `LevelRenderer.renderLevel`: the opaque-terrain line becomes `if (!VBVShaderPack.renderTerrain(...)) { <the game's own line> }`, and the
  translucent-terrain line is skipped when the pack drew the terrain.
* `GameRenderer.renderLevel`: the projection the level is finally drawn with (view bobbing and the nausea wobble included) is handed to the feed.
* `WebGL2Backend.createDevice`: installs `VbvGlBridgeImpl`, a class the patch writes into the backend's package. It gives VBV the page's
  WebGL2 context, the WebGL objects behind the game's buffers and textures, and a way to tell the backend "I changed GL state behind your
  back" (the encoder's own `invalidateStateCache()`, which only that package can reach).

With no pack chosen all of it returns at once: the capture is off, `renderTerrain` answers false, the game draws what it always did.

**The classes** (`VBV/src/main/java/com/melonman106/vbvclient/`):

* `VBVShaderPackFeed`: keeps the frame's draws, then writes the table the page reads: solid and cutout draws as the game made them, translucent
  ones from the last reported to the first (the game draws them reversed), positions as offsets from the camera. A draw without an index
  buffer of its own (almost all of them) uses the game's shared quad index buffer; its first index becomes a byte offset in that buffer's units.
  A vertex that is not the 28 bytes the runtime reads switches the pack off instead of drawing garbage.
* `VBVShaderPack`: the controller. States `OFF`, `LOADING`, `COMPILING`, `RUNNING`, `FAILED`. When a world is showing it reads the chosen
  zip from the browser storage, translates and plans it (S1 to S3, plain Java), and hands the bundle to the page. Each frame it builds the
  frame block (below) and asks the page to run. The game's own terrain is drawn instead whenever the pack cannot take the frame: no world, the
  menu panorama, any dimension but the Overworld, the camera in lava or powder snow, programs still compiling, or any error. An error
  switches the pack off (`FAILED`, with the reason on the Shader Packs screen and in the console) until it is chosen again.
* `FrameBlob` (`shaderpack/`, plain Java) and `hook.js` (page): the per-frame data crosses from Java to the page as one little-endian byte block,
  a 512-byte header of doubles (camera, fov, view and projection matrices, time, weather, sky and fog colours, sizes, atlas, frame number) then
  the draw table. The two sides are tested against each other, at unaligned offsets too.
* `VBVShaderPackJs`: the few JavaScript calls (`@JSBody`), nothing else. `VBVGlBridge`: the interface the backend implements.
* `VBVShaderPackScreen`, reached from **Options > Modded Settings > Shader Packs...**: Off, the packs in the browser storage (paged), **Import
  Pack...** (the file is read once to refuse anything that is not a shader pack), **Options...** (the pack's switches, choices, constants with a
  list and profiles that the pack names on its screens, sliders or profiles; saved per pack under `shaderpack.options.<pack name>` and
  applied when the options screen closes), and a **View** button that shows `colortex0` to `3` or the depth instead of the final picture,
  for finding out why a pack looks wrong.

**Why the page side is split.** The runtime shares the game's GL context. Anything that touches GL between frames, from a promise that
resolves later, would change state the engine believes it knows. So decoding the pack's textures (the only slow, asynchronous part) does no GL
at all, and everything that does GL (`createRuntimeSync`, each frame's run) is called from Java and followed by the engine's state reset.

**A start that never ends.** Before a pack starts, a flag is written to the client's settings; it is removed when the first picture has been
drawn (or the pack failed cleanly). If the game finds the flag at the next start, the page or the game stopped in the middle, and the pack is left off with
a message instead of being started again. (Closing the tab while a pack is still compiling also leaves it off: choose it again.)

**The start-up freeze.** The pack is read, translated, planned and turned into the bundle on the game's main thread, once, when a world first
shows. For Complementary that is likely a few seconds with the game frozen (it was not measured in the game; the same work in the plain-Java
tests takes a few seconds on a fast machine). After that the programs compile a few at a time over the next frames (the game draws its own terrain
meanwhile), about ten seconds of frames on the software renderer used in the tests.

### How S4b is checked

* The whole patch chain (`apply_vbv_patch.py`) applied to a freshly generated game workspace: every anchor matched once, a second run changes
  nothing, the JavaScript-boundary check over 7,698 Java files passes.
* The new Java compiled with `javac` against the game's real source (the library jars are not available where this was done, so small stand-ins
  for joml and TeaVM's JSO types were used): no errors in any new or changed file, and the changed lines of `WebGL2Backend`. Deliberately wrong calls on the
  game's render classes were rejected, which shows the check sees those classes. This says the code fits the game's source; it says nothing about
  how the game behaves.
* `bash VBV/test/run-shaderpack-core-tests.sh` also runs `FrameBlobTests` (the Java encoder, and with node the page's decoder agreeing with it),
  and `VBVShaderPackFeedTests`: the real feed source against stand-ins for the game's types, covering the draw order (including the translucent
  reversal), shared and own index buffers, the default's type and byte offsets, camera-relative origins, growth past the starting array sizes,
  buffers the backend does not know and an unusable vertex format. Breaking the translucent order or the offset scaling makes it fail.
* `run-shaderpack-scene.sh --game` now also runs the page side of the hook (`VbvPack.hook`: start, decode, build, then frames fed from a
  block built the way the game builds it): same pixels as the direct run, a second frame, a second target after the textures are replaced, and a
  garbage block that must give an error and leave the hook failed. With Complementary Reimagined r5.10: 28 sections, no pixel different from the
  direct run, everything above passes (software rendering, so this says nothing about speed).

### What has not been checked, and what may be wrong

Everything in the running game. The honest list of things that could go wrong when it first runs:

* The backend's state after the pack ran. The reset forgets the encoder's program, vertex array, pipeline and bound-texture caches; if the
  engine relies on some GL state the runtime changed that the reset does not cover, the first frames may draw wrongly (garbled interface,
  missing terrain) and the Shader Packs screen's **Off** is the way back.
* Whether the game's main target and its depth can be drawn into the way the compose pass does it, and whether what the game draws afterwards
  sits correctly in front of or behind the pack's terrain, in the real engine and not the test stand-in.
* The hook position: only the opaque-terrain call is replaced, so the sky, the far-terrain (LOD) draw and the game's other earlier draws are in
  the main target first, and the pack's picture covers them only where it drew terrain.
* The projection hand-over (`P^-1 * (the final projection)` folded into the view) is derived from the game's source, not observed.
* How long the start-up freeze is, and whether the page's decode of a large pack's textures takes more memory than a low-end machine has.

## S5: the shadow pass (compiled and tested, never run in the game)

With S4b the pack saw only the sections the game draws (the ones in view), so the sun's shadow maps were cleared and nothing was in shadow.
S5 draws the maps.

**What the game reports.** A mountain behind the player shades the ground in front of them, so the shadow pass needs more than the visible
sections. When a pack with a `shadow` program is running, **Shadows** is on and the frame is one the pack draws (the Overworld, the camera in air; the
other dimensions and the water do not pay for the scan), `LevelRenderer` (patched, `vbvReportShadowCasters`, called in
the same locked block as the loop over the visible sections) also reports **every section the game has already built** within the pack's
`shadowDistance` of the camera (plus 14 blocks, half a section's diagonal), in view or not, nearest columns first, one draw per layer, worked
out exactly as `prepareChunkRenders` does for the visible ones (the same buffer slices, index buffer, first index, base vertex). The feed keeps
them apart from the picture's draws: they come after the others in the table, from `shadowFrom` on (a new header field, `FrameBlob.SHADOW_FROM`,
index 27), and they are only drawn into the shadow maps. A visible section therefore appears twice in the table, once for each part. Draws
that need the game's shared quad indices make the shared index buffer grow to the longest of them, shadow draws included.

**What the page does** (`game.js`, `runtime.js`). Before the pack's other passes it draws the shadow-part draws through the pack's `shadow`
program into the shadow maps, from the shadow view the runtime works out from the sun (or moon) direction and the pack's `sunPathRotation`,
`shadowDistance` and `shadowMapResolution`. Solid and cutout terrain go in one pass with the cutout alpha reference (0 for solid, the cutout
reference for leaves and the like), translucent terrain (water, glass) in the translucent step, so `shadowcolor0` and `shadowtex1` behave as in
the plain runner. The shadow view's origin is snapped to whole shadow texels (`shadowIntervalSize`, 2 unless the pack sets it) so the shadows do
not crawl as the camera moves. With no shadow part in the table, or Shadows off, the maps are cleared as before.

**The player's side.** **Shadows: On/Off** on the Shader Packs screen (next to Done; the choice is kept in the client's settings as
`shaderpack.shadows`; switching it off takes effect on the next frame and removes the whole cost described below). The **View** button
can now also show `shadowcolor0` and `shadowdepth` (the shadow map as grey, white where nothing was drawn) to find out why shadows look wrong.

**Limits, on purpose.**

* Only sections the game has already built can cast a shadow. The game builds what it sees, so terrain behind the player that has never been
  looked at is not in the maps until it has been visited; turning around fixes it. (Building more sections for the shadows would be a different
  and much bigger change.)
* At most 12,000 shadow draws a frame (`VBVShaderPackFeed.MAX_SHADOW_DRAWS`); the nearest are kept, the Shader Packs screen says when the
  farthest were left out. A large render distance with a large `shadowDistance` can reach that.
* Shadows still cost a second terrain draw: the terrain in range is drawn again every frame, one draw call per section and layer. To keep
  that affordable the game caps the shadow map at 1024×1024 (512×512 in Low-End Mode) whatever resolution the pack asks for, and
  changes the pack's `shadowMapResolution` shader constant to the map size that is really made so the pack's own shadow math agrees
  with it; the runtime caches framebuffers, pass records and local uniform tables between frames, and the terrain normal pre-pass runs
  only when a terrain or water program really reads `vbv_Normal`. **Shadows: Off** removes the whole cost. These figures were not timed
  in the game yet.
* Entities, block entities, the hand and particles still do not cast shadows (S6), and the programs that need `shadowcomp` (Complementary's
  coloured lighting, a compute shader) are not translated (S2), as before.
* Nothing was measured in the game.

### How S5 is checked

* The patch applies to a freshly generated workspace (the whole chain) and a second run changes nothing; the new `LevelRenderer` methods were
  compiled with `javac` against the game's real source (errors in them would show; three deliberately wrong calls in them were rejected, which
  shows they are type-checked) and `VBVShaderPack`, `VBVShaderPackFeed`, `VBVShaderPackJs`, `VBVShaderPackScreen` and `FrameBlob` too, with no
  errors in any of them. A tree with only part of the hooks is refused.
* `VBVShaderPackFeedTests` (now 86 checks) covers the shadow part: it follows the picture's draws and keeps its own reporting order, `shadowFrom`,
  camera-relative origins and index offsets for shadow draws, the range gate (no range, no pack, unusable frame), shadow draws alone are not a
  frame, the 12,000 limit (the nearest kept, the caller told to stop, the truncation flag), a new frame starting clean, and an unknown buffer in a
  shadow draw. `FrameBlobTests` and the node `blob_test.js` cover the new header field (and that a wild value is clamped to the table).
* `run-shaderpack-scene.sh --game` hands the page a table whose shadow part has every section of the test world plus **a stone slab 100
  blocks up, outside the camera's view and not in the picture's part of the table**. It then renders the same frame with the slab, without the
  slab and with no shadow draws at all, and requires: the shadow depth is empty without shadow draws, the slab changes the shadow depth, the slab
  darkens the final picture (more pixels than the same frame rendered twice differs by, and darker on average), and the hook path
  with the block built the way Java builds it gives exactly the direct run's picture. Leaving the slab out of the list makes the check fail.
* The new `VBV/examples/shaderpacks/vbv_demo_shadows` (a shadow program and a composite that looks up the shadow map; 7 passes) makes this run in CI
  (workflow 07). Result: the slab darkens 5,859 pixels of a 480 x 270 picture (mean luma 60 lower), the sections in range shade 8,663, and the
  same frame rendered twice is identical. With Complementary Reimagined r5.10 (not in the repository): the slab darkens 10,942 pixels (mean luma 30
  lower) against 3,822 pixels that differ between two renderings of the same frame (the pack's own temporal and noise effects), the
  slab changes 3,282 pixels of its warped shadow depth, and the hook path again gives the direct picture byte for byte. Software
  rendering, so nothing here is a speed figure.

### What has not been checked, and what may be wrong

Everything in the running game, plus: that `getRenderSectionAt` over the whole box and `getRenderSectionSlice` for sections out of view
behave in the real renderer the way they read in the source (the section scan was written from the source and compiled, not observed);
that the shared vertex and index buffers can be drawn from by the pack's shadow draws as they are by the visible ones; what the scan costs on
the game thread with a large `shadowDistance`; and whether the shadow maps, drawn from one frame's section list, lag the picture when sections
are rebuilt (they are read again every frame, so they should not).

## S6a: the pack's own sky (compiled and tested, never run in the game)

Until S6a the sky in the pack's picture was the game's flat sky colour, and the pack's fog, ambient light and reflections were working with
a sky they had never drawn. Complementary Reimagined (like most packs) computes its sky in its `gbuffers_skybasic` program: it works the
view direction out from the pixel position and the inverse projection and writes the whole gradient, horizon haze and procedural clouds
itself. So the pack's sky needs no vanilla sky geometry, only something that covers the screen.

**What the page does** (`game.js`). When the game says so (a new header field, `FrameBlob.SKY`, index 28), the pack has a
`gbuffers_skybasic` program (its own, or the program it falls back to when the pack has `gbuffers_basic`) and the sky is on, the page draws a
unit sphere around the camera, scaled to 80% of the far plane, through that program before the terrain: no depth test, no depth write, no culling,
the camera's turning but not its position, the vertex colour set to the sky colour (`gl_Color`, which such programs read for the base
sky). The terrain then draws over it with the depth test as before, and the compose step copies the **whole** picture into the game's main
target instead of only the pixels where terrain was drawn; the pixels where nothing was drawn get the game's far depth, so the
things the game draws afterwards (entities, particles, weather, clouds) still sort against the pack's picture. With no sky program in the pack, or
Sky off, nothing changes from S5: the game's own sky stays wherever the pack draws no terrain.

**The player's side.** **Sky: On/Off** on the Shader Packs screen (the bottom row is now Shadows, Sky and Done; kept in the client's
settings as `shaderpack.sky`, on by default; it takes effect on the next frame).

**Limits, on purpose.**

* Only the sky program is drawn. The sun and moon quads (`gbuffers_skytextured`) and the vanilla stars are not: a pack in its textured sun and moon
  mode (Complementary's profile-dependent default is sometimes this one) shows no sun or moon disc until a later stage; the procedural
  sun and moon that Complementary draws inside the sky program do appear.
* The header now carries the world day, so `worldDay` and `moonPhase` follow it; the sun and moon quads are still not drawn, and the procedural moon is still full unless the pack uses `moonPhase` itself.
* The game's clouds are still drawn by the game, over the pack's sky and without the pack's lighting; Complementary's own procedural
  clouds are part of its sky and do appear.
* With the pack sky drawn, the game's own sky is not used anywhere in the picture, so **the far-terrain (LOD) draw is covered where the pack's
  picture has no terrain**. (The LOD draw is already not shown in the game at the moment for an unrelated reason: its gate compares the
  fog type against `ATMOSPHERIC`, which the camera's fluid check never returns. That is a separate, existing bug and is not touched here.)
* The colour a sky program gets as its vertex colour is the game's own sky colour for the moment (the same one the header already carries as
  `skyColor`); a pack that wants the vanilla sky's own vertex colours (stars, a gradient in the mesh) does not get them.
* Nothing was seen in the game.

### How S6a is checked

* The patch chain applies to a freshly generated workspace, and `javac` against the game's real source reports no error in `VBVShaderPack`,
  `VBVShaderPackScreen`, `FrameBlob` or the other shader pack classes (a deliberately wrong call to the new toggle and a wrong field name were
  rejected, so they are type-checked).
* `FrameBlobTests` (16 checks) and the node `blob_test.js` (61) cover the new header field and its place in the layout the page reads.
* `run-shaderpack-scene.sh --game` has a new sky check (it runs when the pack has a sky program): the same frame is rendered with the sky on
  and off; the sky must be drawn exactly when asked, at least 5% of the picture must be sky, 98% of those pixels must change, the sky must
  vary (a luma range of at least 8, so a flat colour fails), and no more than 5% of the terrain pixels may change by more than 48/255 (a sky
  drawn over the terrain would change nearly all of them; a pack's fog and ambient light legitimately tint a part of the terrain by a little). The
  colour check was adapted: sky pixels must now be the pack's picture instead of the game's clear colour. Making the page not draw the sky
  makes the check fail (two problems); drawing the dome after the terrain, over it, makes it fail too (62,315 of 62,659 terrain pixels).
* The `vbv_demo_shadows` pack now also has a small `gbuffers_skybasic` (8 passes), so the check runs in CI (workflow 07) with no pack
  from outside. Result: 66,942 sky pixels, all of them change, luma 62 to 238, no terrain pixel changes. With Complementary Reimagined r5.10 (not
  in the repository): the sky shows its gradient, horizon haze and clouds, 66,942 of 66,942 sky pixels change, luma 157 to 221, 21,408 of 62,658
  terrain pixels change a little (fog, ambient light) and none by more than 48/255. A pack with no sky program (`vbv_demo_shaders`) behaves as
  before (the sky pixels are the game's), and the hook path with the block built as Java builds it again gives the direct picture byte for
  byte. Software rendering, so nothing here is a speed figure.

### What has not been checked, and what may be wrong

Everything in the running game, plus: that the real depth the game clears to (0 in the harness, as the game does) lets the entities and
particles sort against the sky-covered picture as described; that the `gbuffers_skybasic` programs of other packs also work from a sphere of
vertices with only positions (a pack that reads a texture coordinate or its own vertex attributes in the sky program would see zeros); and
how the full-screen copy interacts with the game's own post-processing (outline, transparency chain) in the real engine.

## S7a: the terrain's normals (compiled and tested, never run in the game)

The game's chunk vertex has no normal (28 bytes: position, colour, texture coordinates, light), so until now the runtime handed every
terrain vertex the constant `(0, 1, 0)`. A pack's sun lighting, shadow bias, reflections and ambient occlusion all read the normal, so side
faces were lit and shaded like tops. S7a works the real normals out on the page, with no change to the game's mesher or to any Java.

**How.** Before the passes of a frame, `game.js` runs a pre-pass over every draw of the picture's terrain (the draws for the shadow
maps are left out): a vertex shader, no pixels (`RASTERIZER_DISCARD`), transform feedback into a scratch buffer. One *instance* is one quad: the
same vertex buffer is bound four times, 28 bytes apart with a stride of 112 bytes and a divisor of 1, so instance `q` sees the four corners
of the quad `q` (the vertices `4q` to `4q+3`) at once. The normal is the normalised cross product of the quad's two diagonals (the game's quads run
counter-clockwise seen from outside), packed as signed bytes `(x, y, z, 0)`, written once per quad as 16 bytes, which is one 4-byte
normal per vertex in vertex order. The terrain draws then bind the scratch buffer as the pack's normal attribute (3 normalised bytes, stride 4,
the draw's own offset). A draw of `n` indices is taken to be `n / 6` quads, which is how the feed and the test world assume the game's chunk meshes are built
(for the shared index buffer and for the translucent sections' own, sorted ones, which are assumed to only reorder whole quads).

**Safety.** The pass runs only when a compiled terrain or water program of the pack actually reads the normal, once per frame, and checks the GL
error flag after it. On any error it is switched off for the rest of the session, the problem is reported, and the terrain goes on with the old
constant normal, so a failing pass cannot take the picture with it. The harness proves that fallback (a real GL error forced into the pass).
It does not detect an out-of-range vertex read, which the browser's robust buffer access turns into zeros without an error.

**Limits, on purpose.**

* The normal is the quad's geometric one. Where a pack substitutes its own normal for some blocks (foliage and the like, by block id), that waits
  for S7b: the block ids, `at_midBlock`, `mc_midTexCoord` and `at_tangent` are still zero.
* The draws for the shadow maps keep the constant normal.
* The pass is not cached: it runs over every visible section each frame (a vertex-only pass; its cost was not measured on its own, and the real
  cost in the game is not known). A cache keyed by buffer slice would need to know when the game rewrites a slice.
* It assumes the mesh layout above (quads of four consecutive vertices, six indices each, counter-clockwise). A draw that is not built like
  that would get meaningless normals without any error to tell on it. That the game's real meshes are built like that has not been seen running.
* Nothing was seen in the game, and the pass changes GL state (program, vertex array, transform feedback binding, `RASTERIZER_DISCARD`, the
  array buffer binding) the same way the rest of the pack's drawing does; that the game's own state tracking copes is as unproven as for the rest.

### How S7a is checked

* The test world knows the true normal of every vertex it hands over in the game's 28-byte format. The new check 6 of
  `run-shaderpack-scene.sh --game` (it runs when a terrain program reads the normal) renders a frame, reads the scratch buffer back and compares
  every vertex with the world's own normal: **12,848 of 12,848 match** (a dot product above 0.99), none point the wrong way, the fourth byte is
  always 0. It renders the frame once more with the constant normal (the frame's `normals: false`), and the pack's own normal buffer (colortex1
  shown as a picture) must differ on at least 3% of the terrain pixels: 28,967 of 62,659 with the demo packs, 29,159 of 62,656 with Complementary
  Reimagined r5.10 (not in the repository). Both demo packs write the normal to colortex1, so the check runs in CI (workflow 07) with no outside pack.
* With the real pack the picture changes where it should: the sides of blocks, trunks and the hut's walls are now darker than their tops.
  Complementary's shadow check (S5) still passes but its figures move because faces turned away from the sun are no longer treated as sunlit:
  the slab's shadow darkens 9,650 pixels by 29 luma (10,942 and 30 before).
* Breaking the pass makes the harness fail: normals pointing the wrong way (all 12,848 inverted), a pass that writes nothing, normals that are
  never bound to the draws (0 of 62,659 pixels change), and a pass reading outside the buffer (7,120 of 12,848 match) each fail it; a forced GL
  error in the pass falls back and is reported, with the picture and the other checks intact.
* The patch chain, the compile check against the game's real source and all plain tests are unchanged by this stage (it is page code only;
  the hook's summary line now also says `normals`).

## The fuzzy picture: what the pack is told about the previous frame (compiled and tested, never run in the game)

After the first in-game tries the project owner reported that some packs looked very fuzzy. The cause found, with a measured before and after,
is in the runtime, not in the filtering of the block textures (the game's own terrain sampler and the pack's atlas sampler both filter the
same way, and the pack's picture is copied into the game 1:1, with no scaling).

**The cause.** `runtime.js` gave the pack *this* frame's camera as the previous frame's: `gbufferPreviousModelView`,
`gbufferPreviousProjection` (and their inverses), `previousCameraPosition` and its `Int` / `Fract` forms all held the current values.
Complementary Reimagined has temporal anti-aliasing on by default (`DETAIL_QUALITY` 2, the default, defines `TAA`): every frame it
blends the last picture into the new one, looking each pixel up in the last picture at the place it was on the screen then, which it works out
from those uniforms. With the current camera in their place the lookup finds the same screen position, so while the camera moves or
turns the old picture stays put and smears over the new one. A still camera hides it, which is why the browser tests (all static) never
showed it.

**The fix** (page code only, no Java):

* The runtime keeps the pose (view, projection, camera) of the last frame it drew and hands that over as the previous-frame uniforms. The
  first `setFrame` after a drawn frame makes that pose "the previous one"; further `setFrame` calls before the next frame is drawn, or a
  frame number that does not change, do not move it. The first frame, and the first frame after the picture changed size (the history
  buffers are allocated again, so there is no previous picture), get the current pose, which is what OptiFine does too.
* `frameTimeCounter` was `frame number x last frame length`, which jumps by seconds whenever the frame length changes (every wave and
  cloud pattern with it, which also reads as shimmer). It now adds the frame lengths up, as OptiFine does, wrapped at 3600 s.
* `rt.uniformValues()` (a test aid) returns the uniforms worked out for the frame set last.

**How it is checked** (all in the headless browser; the game was not run):

* New demo pack `VBV/examples/shaderpacks/vbv_demo_temporal`: a composite pass that blends every frame with the last one the way TAA does
  (history buffer `colortex2` with `colortex2Clear = false`, a lookup through the previous-frame uniforms, no clamping to the neighbours).
  The terrain colour in it is a smooth pattern that depends only on the point's place in the world, so a right lookup gives the same
  colour again and a wrong one does not. It runs in CI (workflow 07) with `--expect-temporal`.
* New check 7 of `run-shaderpack-scene.sh --game`. (a) The numbers: after frames with different cameras the previous-frame uniforms are the
  last frame's camera (position, `Int`, `Fract`, view, and inverses that really invert), the projection pair is right, calling `setFrame` twice before a
  frame leaves them alone, after a resize they are the current camera, `frameCounter` is the frame number, and `frameTimeCounter` grows by the
  length of each frame whatever the frame numbers are. (b) The picture: the camera walks and turns for six frames, and the last picture is compared with the same
  camera rendered with empty history, once with the real previous-frame numbers and once with this frame's put in their place (the old
  behaviour, through the frame's `uniforms` override). The harness moves the draw table's section offsets with the camera, so the geometry
  moves the way it does in the game. The real numbers must come out less than half as far from the reference as the old ones.
* Results (mean absolute difference from the no-history picture, 0 to 255): the temporal demo pack **1.68 with the fix and 19.94 with the old
  behaviour**; Complementary r5.10 (not in the repository) **1.28 against 4.19**, and the old-behaviour picture is visibly blurred and smeared while the
  fixed one is as crisp as a frame without history. The two other demo packs do not blend frames: both differences are 0, and the check
  does not apply to them.
* Breaking the fix makes it fail, each in its own way: the old behaviour (7 numbers wrong and the picture difference equal), a resize that
  keeps the previous pose, a `setFrame` that moves the previous pose every time, and the old clock formula (1.02 and 9.08 s steps for 0.02 and 0.05).
* While writing the check, a mistake in the check itself turned up and was fixed: the hook check reused a camera the temporal check had
  turned, and the draw table was not moved with the camera, which made the pack's correct reprojection look wrong.

**What has not been checked.** Whether this is the whole of what the project owner saw: only what is above was measured. If a pack still looks soft
in the game with a still camera, the next suspects (not yet examined) would be the game's own resolution scale and the pack's own sharpening
and filter options. The picture is checked at 480 x 270 in software GL, not at the game's size. The game itself was not run, and that the
game hands over the poses the way the harness does is the same assumption as for the rest of the hook.

## More packs: Bloom, MakeUp Breezy, Solas (compiled and tested in a browser with software GL, never run in the game)

Three more packs were tried with the harness beyond the demo packs and Complementary Reimagined: Bloom 1.4, MakeUp Breezy 1.0.1 and Solas
Shader V3.9 (none of them is in the repository, see "Licence" above). Each one found something the other packs had not, and each fix has a
check of its own:

* **A variable named like a function (Bloom).** `uniform sampler2D texture;` hides the `texture()` function in GLSL ES 3.00 (OptiFine's old
  GLSL 1.20 had no such function). The translator now renames an identifier from a short list of function names (`texture`, `round`, `trunc`,
  `transpose`, `inverse`, ...) when it is *not* followed by `(` to `vbv_v_<name>`, and the runtime strips that prefix again when it works out
  what a sampler means (`texture` is still the block atlas). Calls are left alone.
* **Dimension uniforms (Bloom).** `hasSkylight`, `hasCeiling` and `ambientLight` were not supplied; Bloom's first line of shadow code is
  `if (!hasSkylight) return 1.0`, so every shadow was off. They have the Overworld's values now (1, 0, 0).
* **`gl_FogFragCoord` (MakeUp).** Passed from the vertex to the fragment shader as `vbv_FogFragCoord`.
* **Expressions of custom uniforms (MakeUp).** `uniform.vec2.taaOffset = vec2(...)` could not be read (the language had no vector makers, so the
  uniform was a single number and WebGL refused `uniform2fv` with it), and `gbufferProjection.1.1` (one element of a matrix, written column then
  row) did not parse. `vec2`, `vec3`, `vec4` (and `ivec2..4`) now make arrays, `name.col.row` reads one element of a matrix, and a custom uniform
  keeps all of its numbers. `VBV/test/shaderpack_runner/expr_test.js` (run by `run-shaderpack-core-tests.sh`) is the first test of the
  expression language by itself: operators, `if()` with several conditions, `in()`, `smooth()`, the vector makers, matrix elements, unknown names.
* **The old buffer names (MakeUp).** `const int gaux3Format = R16F;` is the format of `colortex6`. The planner only read `colortexNFormat`, so MakeUp's
  exposure buffer was 8 bits and clamped (the picture was black in the first seconds and stayed too dark). `gcolor`, `gdepth`, `gnormal`,
  `composite` and `gaux1..4` now take the same `Format`, `Clear`, `ClearColor` and `MipmapEnabled` constants as `colortex0..7`; an explicit
  `colortexN` constant wins.
* **`MC_OS_MAC` (Solas).** Solas switches its floodfill (coloured block light) and voxel lighting on when the system is not a Mac. They need image
  load/store and compute shaders, which WebGL2 does not have, and the macOS OpenGL driver stops at the same place (OpenGL 4.1). VBV therefore
  reports `MC_OS_MAC`; packs that test it switch such features off themselves. Without it Solas read a 3D texture that nothing ever wrote and the
  block light went black near the player. Complementary Reimagined also tests the macro (improved rain and bloom smoothing are off with it) and
  was run again: its picture and checks are as before.
* **`MC_RENDER_QUALITY` and `MC_SHADOW_QUALITY` (Solas)** are float macros (1.0) in the shader sources.

**What the harness says now.** Bloom: every program runs, shadows reach the picture, the sky varies. MakeUp Breezy: every program but one runs, shadows
and sky as above. The one that does not compile is `world0/gbuffers_entities_glowing`: the pack's `solid_blocks_fragment.glsl` uses `finalLight` in
a branch where the glowing-entity build never declares it, so OptiFine would refuse it too; it is a bug of the pack, and entities are drawn by the
game anyway. Solas: every program runs, the sky and the shadows are right. Its slab-shadow check cannot be read (the pack's TAA gives a different
picture for two identical frames, 2,000 pixels), so the harness records that in its notes and relies on the world's own shadows (37,000 pixels,
30 levels darker) for that pack.

**Changes to the harness.** The motion check (`meanDiffBetweenPaths`) compares the two ways of giving the pack the previous camera with each
other, and only fails a pack that depends on it; a pack with other history (MakeUp's exposure takes a second to settle) is far from the "fresh"
frame in both ways and was wrongly failed before. The shadow check leaves out the pixels the pack changes by itself between two identical
frames. Run with `--frames 40` for packs that adapt over time.

**What is not done.** Solas's coloured lighting, and anything that writes an image or runs a compute shader, is off (see `MC_OS_MAC` above); the
pack's other programs are unaffected. All of this is measured in software GL at 480 x 270, not in the game.

## Runtime cost and the small compatibility fixes

The hot path of `runtime.js` no longer makes new JavaScript and typed arrays for every uniform, pass and draw. Each active uniform
keeps one reusable buffer (float or int, sized for arrays and matrices), matrices are copied into it in place, and
`vbv_ModelViewMatrixInverse`, `vbv_ProjectionMatrixInverse` and `vbv_NormalMatrix` are worked out only when the program's active
uniforms include them. Per-draw model-view matrices use scratch arrays; the lighting texture matrices, quad matrices, base
normals offsets and compose matrices are reused; framebuffer completeness is cached by attachment key and cleared when targets
are rebuilt; sampler declarations and places are found once per program and pack texture lookup uses a per-pass map; blend factors
are cached; sampler objects are unbound only for the units a pass bound. The game starts the runtime with `checkErrors: false` and
`game.js` calls `drain('frame')` once at the end of the frame (the browser tests keep the default check after every pass). On the
Java side the frame header, matrix scratch, LOD colour/offset/identity and the entity-culling box test no longer allocate per
frame or per block entity. Each program now keeps one reusable draw context with its matrix uniform handles, and a terrain
section gets its `vbv_ModelViewMatrixInverse` and `vbv_NormalMatrix` from the frame's view instead of a fresh 4x4 inverse:
for an affine view, the inverse of view x translate(x, y, z) is translate(-x, -y, -z) x view inverse, and a translation
leaves the normal matrix unchanged. A view that is not affine uses the general inverse as before. The section model-view and
its inverse are written straight into the program's float32 uniform buffers (one copy fewer for each), typed-array values are
copied into uniform buffers with `TypedArray.set`, and the normal matrix is uploaded once per program, view and frame. The
pass-level inverse of the world and shadow view reuses the inverse `setFrame` already computed, sampler pack textures and
the parsed default expressions of a pass's uniforms are looked up or parsed once instead of every pass or frame, and a
geometry or shadow pass is skipped when its layer has no draws. `math_test.js` checks the fast path against the general
inverse and normal matrix for every test view and offset, and the matrices written into float32 buffers.

One fault came with those caches: the runtime stores its report entry, target buffers, draw-buffer list, write textures and parsed
uniform defaults on the pass objects of the bundle it is given, and the hook check in the scene runner handed the hook
`JSON.stringify(bundle)` after the direct runtime had run. The JSON copy carried the cached target buffers, with their WebGL textures
turned into `{}`, and the hook's new runtime took them for its own: its first terrain draw failed in `framebufferTexture2D`
(`parameter 4 is not of type 'WebGLTexture'`). `createRuntimeSync` now clears these fields on the pass objects before it starts, and
the runner takes the bundle text before the first runtime runs, the way the game gets it from Java (`PackBundle.json` is a string).
`run-shaderpack-scene.sh --game` passes again with every demo pack (hook: same pixels as the direct run, a second frame and another
target both run, a garbage block is refused).

Compatibility additions in the same pass:

* `velocity` is supplied as `(0, 0, 0)` (it is no longer an unsupplied uniform), `centerDepthSmooth` moves towards the centre depth
  each frame, and the header carries the full world day so `worldDay` and `moonPhase` follow the world's clock.
* A pack texture bound to a sampler whose name the translator renamed (`texture` becomes `vbv_v_texture`) is now found: the
  runtime strips the `vbv_v_` prefix when it matches a pass's texture list.
* The plan's real-pack check now expects no unsupplied uniforms, and the frame-blob tests cover the new world-day header entry.

These changes were checked with the plain-JVM shader pack core tests (`run-shaderpack-core-tests.sh`, including the Java/JavaScript
frame-block test) and the Node syntax, expression and math tests (`expr_test.js`, `math_test.js`); the browser scene/GL checks and
the game were not run in this change.

## What the pack does not draw yet

Entities, the hand, particles, weather and the clouds stay the game's own, drawn on top without the pack's lighting, and they cast no
shadows. The sky is the pack's own (S6a) but without sun and moon quads or stars. Terrain that the game has not built yet casts none either. The normals of the terrain are real (S7a), but the block ids, `at_midBlock` and `mc_Entity`
are zero until S7b, so a pack that treats blocks differently by id draws them alike. The Shader Packs screen's **Options...** page edits the pack's
switches, choices, constants with a list and profiles that the pack names on its screens, sliders or profiles; the choices are saved per pack and
the pack starts again when the screen closes. Sliders and promoted constants without a list are not drawn yet. Only
the Overworld. The sun's direction is derived from the time of day instead of the game's own sun angle. `velocity` is a zero vector
because no entity motion is fed yet. A pack whose last pass writes five buffers is cut on a context with four draw buffers.

## S1 tests

`bash VBV/test/run-shaderpack-core-tests.sh` (also run by workflow 07) covers each reader class on a small pack made up for the
test. With a real pack:

```
SHADERPACK_ZIP=/path/to/ComplementaryReimagined_r5.10.zip bash VBV/test/run-shaderpack-core-tests.sh
```

it also checks that the pack reads without problems, that its screens, profiles and sliders fit its options, that every
program of every dimension expands with no missing include or unreadable condition, that `shaders.properties` still reads
cleanly with each option set to each of its other values, and that each such value is written into the line that declares the
option. Against Complementary r5.10 that is 429 options and 111 programs (about 11,800 checks). These checks say the reader
agrees with itself on that pack. They do not say the shaders work (see S2 above for compiling them).
