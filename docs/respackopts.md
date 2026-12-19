# Resource pack options (Respackopts)

Some resource packs ship a `respackopts.json5` file that describes **options** for the pack (turn a texture variant on
or off, pick a colour scheme, set a number) in the way of the [Respackopts](https://modrinth.com/mod/respackopts) mod.
VBV reads that file, shows the options on a screen, and applies the player's choices to the pack: files are switched on
or off, replaced by alternatives, or have values written into them.

> **Status:** this is a first version. It is compile-checked; imported mods can also carry options, and the parts that use no game classes (JSON5 reader,
> condition language, option definitions, saved values, `.rpo` rules) are covered by plain-JVM tests
> (`VBV/test/run-rpo-core-tests.sh`), and the glue between them and a resource pack was run once over an in-memory pack
> on a plain JVM. **It has not been run in the game**: the hooks into the game's pack screen and loading, and the option
> screens, are untested in a real session. It is a reading of the public Respackopts documentation, not a copy of the
> mod, so a pack can behave differently from how it does under the original; see [What is different or unsupported](#what-is-different-or-unsupported).

## For players

1. Open **Options → Resource Packs** and switch the pack on. A pack that has options shows the Mod Menu settings
   button (the sliders icon) at the right end of its row in the **Selected** list, in the same corner where an
   imported pack's delete button sits in the **Available** list. Packs without options have no button.
2. Press it. If the pack's options cannot be read, a short message says why instead of opening the screen. Otherwise
   toggles switch on press, choices cycle on press, sliders drag, numbers and texts are typed, and a category opens a
   screen one level down. **Presets** (when the pack has them) sets several options at once, and **Reset all** puts
   everything back.
3. Changes are saved a moment after the last one. Pressing **Done** on the pack's screen reloads the resource packs
   when something that needs a reload changed. The pack is on, because its button only appears on the Selected side.

Options are stored in the browser, in the same storage as the imported mods, as `vbv/rpo/<pack id>.json`. Only values
that differ from the pack's defaults are written, and a pack back at its defaults has no file.

### Imported mods

An imported mod can ship `respackopts.json5` and `.rpo` files too. The mod's files are kept when its zip is read, and
its in-memory resource pack serves `respackopts.json5` and the root `.rpo` file as root files and `assets/**/*.rpo`
as resources, so the same `Pack.open()` hook applies the options. In the in-game **Mods** screen, select the imported
mod and press the knob (its tooltip says **Pack options**) to edit them. The integrated server does not read these
client options. Imported-mod options are still untested in a live game, like the rest of this feature.

Names and hover texts come from the pack's own language files when it has them; otherwise the option's name is written
out as words (`alternativePickaxe` becomes "Alternative pickaxe").

### Try it: the example pack

`VBV/examples/packs/respackopts_demo` is a small pack that uses every kind of option, so you can see the screens work
without finding a pack that has them. The textures are drawn by the build script (nothing binary is in the repository):

```
python3 VBV/examples/build_example_packs.py        # writes VBV/examples/dist/respackopts_demo.zip
```

Import the zip with **Options → Resource Packs → Import Pack...**, switch it on, then press the settings button on its
row in the **Selected** list. It has:

| Option | What it does |
| --- | --- |
| Red diamond texture (toggle) | `diamond.png.rpo` shows a red diamond while it is on |
| Emerald colour (choice: Normal, Blue, Red) | blue and red swap in a coloured emerald; red uses a `fallback` |
| Name on the diamond (text) | filled into the diamond's name in the language file (`${who}`) |
| Extras → Emerald level (slider 1–5) | filled into the emerald's name (`${level}`) |
| Extras → Purple gold ingot (toggle) | a purple ingot, only when `version('minecraft', '>=1.20')` is true |

Two presets (**all-on** and **reset-look**) are included. Look at the items in the creative inventory or the recipe
book to see the changes. Two things to know: the text option may hold letters and spaces only, because it is written
into a JSON file, and the option screens find the nested names through the dotted path (`extras.level`), which is an
assumption about the language keys of categories (see below). The pack's files are read by a plain-JVM check
(`run-rpo-core-tests.sh`); like the rest, it has not been run in the game.

## For pack authors

### The files

| File | Where | What it does |
| --- | --- | --- |
| `respackopts.json5` | pack root | Names the pack, lists its options. A pack without it is never touched. |
| `<file>.rpo` | next to a file, e.g. `assets/minecraft/textures/item/pick.png.rpo` | Rules for that file. |
| `.rpo` | inside a folder (or at the pack root) | Rules for everything in that folder. |
| `assets/respackopts/presets/<name>.json5` | pack | A preset: some option values, shaped like `conf`. |

All files are JSON5: comments, keys without quotes, single-quoted strings, trailing commas, hexadecimal numbers.

### `respackopts.json5`

```json5
{
  id: 'examplePack',            // letters, digits, underscore; starts with a letter; up to 64
  version: 14,                  // the Respackopts format version; 8 or newer is supported
  capabilities: ['FileFilter', 'DirFilter'],   // read, but not enforced
  conf: {
    alternativePickaxe: true,                       // a toggle
    someCategory: {                                 // a category: a nested object, reached as someCategory.name
      someNumberOption: 5,                          // a number box
      someSelectionOption: ['optionOne', 'optionTwo', 'optionThree'],   // a choice; the first is the default
      someSliderOption: { min: 0, default: 5, max: 10 },                // a slider
    },
    label: { type: 'string', default: 'hi' },       // advanced form
    count: { type: 'integer', default: 3, min: 1, max: 7, reloadType: 'Simple' },
    mode:  { type: 'enum', values: ['a', 'b'], default: 'b' },
  },
}
```

| Form | Becomes |
| --- | --- |
| `true` / `false` | toggle |
| a number | number box (default = the number) |
| a text | text box (default = the text) |
| a list of texts | choice (first is the default; duplicates and empty lists are skipped) |
| `{min, default, max}` | slider, in whole steps when all three are whole numbers |
| `{type: 'boolean' \| 'string' \| 'text' \| 'number' \| 'integer' \| 'enum', default, min, max, values, reloadType}` | that type; a slider when it has both `min` and `max` |
| a nested object without those keys | category |

`reloadType: 'Simple'` means a change needs no resource reload; anything else (or nothing) means it does. Defaults are
brought into range, an unknown default choice becomes the first one. An entry that cannot be read is skipped and
reported; the others stay.

### `.rpo` rules

```json5
{
  condition: 'alternativePickaxe',                              // use this file only while true
  fallback: 'assets/minecraft/textures/item/alt.png',           // otherwise use this one (or a list)
  expansions: { n: 'count', twice: 'count * 2' },               // ${n} and ${twice} in the file's text
}
```

* All paths are pack paths with `/`, starting at `assets/`.
* A file whose condition is false and that has **no** fallback is left out, as if the pack did not contain it. A folder
  rule hides everything inside the folder, including deeper folders.
* With `fallback` (a text) or `fallbacks` (a list), the first candidate is used that has no rule of its own or whose own
  condition is true. That is how "pick one of three" works: the first `.rpo` has the condition and the list, the later
  ones only a condition. For a folder, the single fallback is another folder that takes its place.
* `expansions` replace `${name}` in the file's text (read as UTF-8) with the value of the script, written as text (whole
  numbers without `.0`). A placeholder that is not defined, or whose script fails, is left as written. Files larger than
  4 MiB are not expanded.
* A file that has only `expansions` is never hidden.
* If a condition cannot be read or evaluated (unknown option, syntax the language does not support), the file is kept
  and the problem is reported. Two files that name each other as fallbacks end up left out; they never loop.

### Presets

`assets/respackopts/presets/<name>.json5` holds only the values it sets, shaped like `conf`:

```json5
{ alternativePickaxe: false, someCategory: { someNumberOption: 8 } }
```

A value that matches no option, or does not fit (a choice that does not exist, a text for a toggle), is skipped and the
screen says how many. A broken preset file is reported and ignored. Up to 32 presets are read, in name order.

### Language keys

The option screens look for these keys in the game's language, so a pack translates them in its normal `lang` files:

| Key | Text |
| --- | --- |
| `rpo.<id>.<option>` | the option's name (`<option>` is the dotted path, e.g. `someCategory.someNumberOption`) |
| `rpo.<id>.<option>.tooltip` | a hover text |
| `rpo.<id>.<option>.<choice>` | the name of one choice of a choice option |

Without them the screens write the name out as words. Language files of a pack are only in effect while the pack is on.

### Conditions and expansions

A script is one expression. Anything outside the list below is an error, never a guess.

| What | Written |
| --- | --- |
| values | numbers, `'text'` or `"text"`, `true`, `false` |
| options | by name: `alternativePickaxe`, `someCategory.someOption` (the pack's id may come first: `examplePack.someOption`) |
| choices | `entry.choice` is true when selected; `entry.value` is the selected choice; `entry[1]` is true when the second choice is selected; as a number a choice is its position; as text it is its name; `entry == 'name'` works |
| arithmetic | `+ - * / %`, unary `-`, parentheses; `+` also joins text; division by zero is an error |
| comparison | `< <= > >= == !=` on numbers, text, dates and times |
| logic | `!` not, `&` and, `\|` or (both sides are always evaluated) |
| text | `\|\|` joins anything into text: `'Count: ' \|\| count` |
| `version('id', 'predicate')` | true when the mod or game `id` is present and matches; predicates like `>=26.0`, `<27`, `~26.1`, `^26.0`, `1.x`, several joined by spaces (and) or `\|\|` (or). Works for `minecraft`, the faked Fabric pieces and enabled imported mods; an absent mod is false. A blank predicate, or an operator with no version, is an error |
| dates and times | `date(2026, 12, 25)`, `time(13, 5, 0)` (must be real dates and times), `date.today` with `.year .month .day`, `time.now` with `.hour .minute .second` (the player's local time) |

Not supported: `&&`, lambdas, assignments, `runScript` and the other script-file features. Scripts longer than 4000
characters are refused.

## What is different or unsupported

* **Format versions.** Only `version: 8` or newer (conditions written as strings). Packs of format 1–7 (conditions as
  JSON graphs) still show the settings button, but pressing it explains that the format is too old; the pack itself is
  served exactly as it is, without options.
* **The language is a reading of the docs.** The Respackopts documentation has no precedence table; the usual C-like
  order is used (lowest to highest: `||`, `|`, `&`, `== !=`, `< <= > >=`, `+ -`, `* / %`, unary, then `.` `[]` `()`). The
  docs list `==` and `!=` as "xor" and "xnor" on booleans but use `==` as plain equality in their examples; equality is
  implemented. If a pack relies on a different order or meaning, put parentheses in it or tell me.
* **Only client resources are filtered.** Data packs and the pack's root files (`pack.mcmeta`, `pack.png`) are served as
  they are.
* **Capabilities are not enforced** (`FileFilter`, `DirFilter`, `Shaders`, ...): `.rpo` files work whatever the pack
  lists. The `Shaders` capability and the GLSL option include are not implemented.
* **Button.** The settings button is on the **Selected** side only. A pack that is switched off has to be switched on
  before its options can be opened. Packs whose options cannot be read still show the button and explain the problem
  when it is pressed. The Data Packs screen of Create World uses the same screen class with a different repository and
  gets no buttons.
* **Reload.** Leaving a pack's option screen reloads the packs once, when it is on and something that needs it changed.
  "On" means as currently picked on the resource pack screen: the game updates its selection as soon as you move a pack,
  and only reloads when you press **Done** there. So the reload from the option screen also loads any pack you moved but
  have not confirmed yet, and **Done** then settles the final state (which can mean a second reload).
* **Values for several versions of a pack** are shared by pack id.

## How it works

* `Pack.open()` hands the opened resources to `RpoPacks.wrap`. Without a `respackopts.json5` at the pack root (nearly every
  pack) they come back as the same object. With one, they are wrapped in `RpoPackResources`. This only happens in the
  page, not in the integrated server's worker.
* The wrapper reads the pack's option files **the first time a resource is asked for**, not when the pack is opened,
  so looking at a pack's icon costs nothing. It then answers `getResource` and `listResources` for client resources
  through the rules, and passes everything else straight through. Hidden files are not listed; a file with a fallback is
  listed under its own name but serves the fallback's bytes.
* If anything is wrong (the root file is broken, the format is too old, an unexpected error) the pack is served as it
  is and the reason is shown when the settings button is pressed.
* Option values are loaded from `vbv/rpo/<id>.json` when the options are read, so a change takes effect at the next
  resource reload.

The code is in `VBV/src/main/java/com/melonman106/vbvclient/rpo/` (the first six files and `RpoLabels` use no game
classes), `VBVRpoPackOptions`, `VBVRpoConfigScreen` and `VBVRpoPresetsScreen`. The build-time hooks are in
`VBV/patch/patch_rpo_hooks.py` (eight additive edits plus removing the first version's footer button; each has its own
marker, so a re-run changes nothing).

## Limits

| Thing | Limit |
| --- | --- |
| `respackopts.json5` | 4,000,000 bytes; 1,000,000 characters of JSON5; 40 levels deep |
| options | 500 entries, 8 category levels, texts cut at 200 characters |
| `.rpo` files | 20,000 rules, 64 KiB each, 32 fallbacks and 64 expansions per rule |
| presets | 32, 64 KiB each |
| scripts | 4,000 characters, 64 levels deep |
| expanded files | 4 MiB |

## Tests

`bash VBV/test/run-rpo-core-tests.sh` (also run by workflow 07) compiles the plain-Java core and runs the checks: JSON5,
every operator and the documented examples of the condition language, option definitions and their limits, saved values,
damaged saved data, presets, `.rpo` rules (conditions, fallbacks, pick-one-of-three, folders, expansions, bad input),
labels, and the example pack (its files must parse without problems, and every option must do what its rules say). They cover the rules, not the game: the hooks, the wrapper inside a real resource reload and the option
screens have not been run in a session.
