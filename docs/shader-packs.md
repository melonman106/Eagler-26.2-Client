# OptiFine shader packs

> **Status: in progress, nothing visible in the game yet.** Shader packs do not work in the client. The first stage (S1,
> the pack reader) exists and is covered by plain-JVM tests; no game code has been changed. The plan is in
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

## Tests

`bash VBV/test/run-shaderpack-core-tests.sh` (also run by workflow 07) covers each class on a small pack made up for the
test. With a real pack:

```
SHADERPACK_ZIP=/path/to/ComplementaryReimagined_r5.10.zip bash VBV/test/run-shaderpack-core-tests.sh
```

it also checks that the pack reads without problems, that its screens, profiles and sliders fit its options, that every
program of every dimension expands with no missing include or unreadable condition, that `shaders.properties` still reads
cleanly with each option set to each of its other values, and that each such value is written into the line that declares the
option. Against Complementary r5.10 that is 429 options and 111 programs (about 11,800 checks). These checks say the reader
agrees with itself on that pack. They do not say the shaders work: nothing has been compiled or run yet.
