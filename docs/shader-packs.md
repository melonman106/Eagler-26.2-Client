# OptiFine shader packs

> **Status: in progress, nothing visible in the game yet.** Shader packs do not work in the client. Two stages exist: S1
> (the pack reader) and S2 (the GLSL translator), both covered by plain-JVM tests, and S2 is also checked by compiling its
> output in a browser. No game code has been changed. The plan is in
> [`docs/superpowers/specs/2026-12-02-optifine-shader-packs-design.md`](superpowers/specs/2026-12-02-optifine-shader-packs-design.md).

The goal is to load a normal OptiFine/Iris-style shader pack, with **Complementary Reimagined r5.10** as the reference, on the
WebGL2 backend. The stages are S1 reader, S2 GLSL translator, S3 pass plan and runner, S4 first game hook, S5 shadow pass,
S6 entities and the rest, S7 block ids from the chunk mesher, S8 screens. This page describes what is built.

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
* `__VERSION__` is defined as 130. `GL_ES` is not defined, `IS_IRIS` is not defined, `MC_OS_*` and `MC_GL_VENDOR_*` say "other".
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
  fault, but the options reader lists these as options, so S8 has to decide what the settings screen does with an option that no
  screen lists.

**That says the browser's shader compiler accepts the translated code. It does not say a program draws anything, that it
draws the right thing, or that a GPU driver behaves like the one used.** Nothing has been run in the game.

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
