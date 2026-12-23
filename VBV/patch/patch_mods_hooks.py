#!/usr/bin/env python3
"""Wire VBV's importable-mods system into the generated Eagler 26.2 sources.

Five hooks, each with its own exact marker so a re-run never applies one twice:

* BuiltInRegistries.bootStrap(): register the imported mods' items after the game's own registries are filled and
  before they freeze (the same moment Fabric lets a mod register content). This runs on the page and in the
  integrated-server worker, which is how both sides end up with the same item ids.
* Minecraft constructor: offer every registered mod as a required resource pack (textures, models, language files).
* CreativeModeTab.buildContents(): append a mod's items to the creative tabs it asked for.
* RecipeManager.apply(): merge recipes declared by imported mods into the map the game just loaded.
* ItemModelResolver.appendItemLayers(): let a mod's models.json choose the model a stack is drawn with.

Fail closed: every anchor must match exactly once, and nothing is written unless all of them do.
"""
from pathlib import Path
import sys

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"

EDITS = [
    (
        "net/minecraft/core/registries/BuiltInRegistries.java",
        "register-items",
        "// VBV_MODS_HOOK: register-items",
        "   public static void bootStrap() {\n"
        "      createContents();\n"
        "      freeze();\n",
        "   public static void bootStrap() {\n"
        "      createContents();\n"
        "      // VBV_MODS_HOOK: register-items\n"
        "      com.melonman106.vbvclient.mods.ModBootstrap.registerAll();\n"
        "      freeze();\n",
    ),
    (
        "net/minecraft/client/Minecraft.java",
        "resource-pack-source",
        "// VBV_MODS_HOOK: resource-pack-source",
        "      this.resourcePackRepository = new PackRepository(clientPackSource, this.downloadedPackSource.createRepositorySource(), directoryPacks);\n",
        "      // VBV_MODS_HOOK: resource-pack-source\n"
        "      // VBV_BUNDLED_PACK_SOURCE: imported mods and bundled packs share this repository.\n"
        "      this.resourcePackRepository = new PackRepository(\n"
        "         clientPackSource,\n"
        "         this.downloadedPackSource.createRepositorySource(),\n"
        "         directoryPacks,\n"
        "         new com.melonman106.vbvclient.mods.ModPackSource(),\n"
        "         new com.melonman106.vbvclient.VBVEmbeddedPackSource()\n"
        "      );\n",
    ),
    (
        "net/minecraft/world/item/CreativeModeTab.java",
        "creative-tabs",
        "// VBV_MODS_HOOK: creative-tabs",
        "      this.displayItemsGenerator.accept(parameters, displayList);\n",
        "      this.displayItemsGenerator.accept(parameters, displayList);\n"
        "      // VBV_MODS_HOOK: creative-tabs\n"
        "      com.melonman106.vbvclient.mods.ModItemGroups.append(this, stack -> displayList.accept(stack));\n",
    ),
    (
        "net/minecraft/world/item/crafting/RecipeManager.java",
        "imported-recipes",
        "// VBV_MODS_HOOK: imported-recipes",
        "   protected void apply(final RecipeMap recipes, final ResourceManager manager, final ProfilerFiller profiler) {\n"
        "      this.recipes = recipes;\n",
        "   protected void apply(final RecipeMap recipes, final ResourceManager manager, final ProfilerFiller profiler) {\n"
        "      // VBV_MODS_HOOK: imported-recipes\n"
        "      this.recipes = com.melonman106.vbvclient.mods.ModRecipes.augment(recipes, this.registries);\n",
    ),
    (
        "net/minecraft/client/renderer/item/ItemModelResolver.java",
        "item-model-overrides",
        "// VBV_MODS_HOOK: item-model-overrides",
        "      Identifier modelId = item.get(DataComponents.ITEM_MODEL);\n"
        "      if (modelId != null) {\n",
        "      Identifier modelId = item.get(DataComponents.ITEM_MODEL);\n"
        "      // VBV_MODS_HOOK: item-model-overrides\n"
        "      modelId = com.melonman106.vbvclient.mods.ModModelHooks.override(item, modelId);\n"
        "      if (modelId != null) {\n",
    ),
]

# Eaglercraft 26.4.1 moved the registry bootstrap into BuiltinRegistryBuilder and builds the
# RecipeManager from the recipe registry lookup. Same hooks, new anchors.
IS_26_4 = (JAVA / "com" / "mojang" / "renderpearl").is_dir()
OVERRIDES_26_4 = {
    "register-items": (
        "      this.createContents();\n"
        "      this.freeze();\n",
        "      this.createContents();\n"
        "      // VBV_MODS_HOOK: register-items\n"
        "      // Only the game's own root registry (BuiltInRegistries) gets the imported mod content.\n"
        "      if (\"root\".equals(this.registry.key().identifier().getPath())) {\n"
        "         com.melonman106.vbvclient.mods.ModBootstrap.registerAll();\n"
        "      }\n"
        "      this.freeze();\n",
    ),
    "imported-recipes": (
        "      this.recipes = RecipeMap.create(recipeRegistries);\n",
        "      // VBV_MODS_HOOK: imported-recipes\n"
        "      this.recipes = com.melonman106.vbvclient.mods.ModRecipes.augment(RecipeMap.create(recipeRegistries), registries);\n",
    ),
}
if IS_26_4:
    EDITS = [
        (rel, label, marker, *OVERRIDES_26_4.get(label, (anchor, replacement)))
        for rel, label, marker, anchor, replacement in EDITS
    ]
    EDITS = [
        ("net/minecraft/core/registries/BuiltinRegistryBuilder.java" if label == "register-items" else rel,
         label, marker, anchor, replacement)
        for rel, label, marker, anchor, replacement in EDITS
    ]

# Validate and stage every edit before writing any file.
staged = {}
for rel, label, marker, anchor, replacement in EDITS:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing")

    text = staged.get(path)
    if text is None:
        text = path.read_text(encoding="utf-8")

    if marker in text:
        staged[path] = text
        continue

    count = text.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV mods hook '{label}' anchor matched {count} time(s) "
            f"in {rel}; expected exactly 1"
        )

    staged[path] = text.replace(anchor, replacement, 1)

changed = []
for path, text in staged.items():
    if text != path.read_text(encoding="utf-8"):
        changed.append(path)

for path in changed:
    path.write_text(staged[path], encoding="utf-8")

print(
    f"[VBV mods] verified {len(EDITS)} distinct hooks "
    f"({len(changed)} file(s) updated)"
)
