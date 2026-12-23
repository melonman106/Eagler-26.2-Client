#!/usr/bin/env python3
"""OptiFine Custom Item Textures (CIT): the item-model and render-state hooks.

Three source files are edited together, or none are:

  1. ItemModelResolver.appendItemLayers - ask VBVCit for a per-stack model override before the
     item model runs, then let VBVCit replace the sprites the model produced.
  2. ItemStackRenderState - the vbvCitRemap helper walks the active quad layers and replaces each
     quad with one that uses the CIT sprite. Geometry, tint and render type are kept.
  3. ModelManager.reload - rescan the rules on the reload thread, so F3+T reads the new pack's CIT
     files and the first item render does not parse them. The resource manager itself is a stable
     object, so an identity check alone cannot see a reload.

The parser and rule matching live in VBVCit.java and use no game classes for parsing. Every anchor
must match exactly once, or the script aborts before writing anything; a second run is a no-op.
The anchors were checked against the pinned U2 workspace commit in 02-compile-eagler-vbv.yml.
"""
from pathlib import Path
import sys

MARKER = "VBV_CIT"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
CIT = "com.melonman106.vbvclient.VBVCit"

RESOLVER = "net/minecraft/client/renderer/item/ItemModelResolver.java"
RESOLVER_ANCHOR = (
    "      if (modelId != null) {\n"
    "         output.setOversizedInGui(this.getItemProperties(modelId).oversizedInGui());\n"
    "         this.getItemModel(modelId).update(output, item, this, displayContext, level instanceof ClientLevel clientLevel ? clientLevel : null, owner, seed);\n"
    "      }\n"
)
RESOLVER_HOOK = (
    "      if (modelId != null) {\n"
    "         // VBV_CIT: an OptiFine CIT model rule can replace the item model for this stack.\n"
    f"         modelId = {CIT}.modelOverride(item, modelId, displayContext, level, owner);\n"
    "         output.setOversizedInGui(this.getItemProperties(modelId).oversizedInGui());\n"
    "         this.getItemModel(modelId).update(output, item, this, displayContext, level instanceof ClientLevel clientLevel ? clientLevel : null, owner, seed);\n"
    "         // VBV_CIT: a CIT texture rule replaces the sprites the baked model just produced.\n"
    f"         {CIT}.applyTexture(output, item, displayContext, level, owner);\n"
    "      }\n"
)

MODELS = "net/minecraft/client/resources/model/ModelManager.java"
MODELS_ANCHOR = (
    "      ResourceManager manager = currentReload.resourceManager();\n"
    "      CompletableFuture<EntityModelSet> entityModelSet = CompletableFuture.supplyAsync(EntityModelSet::vanilla, taskExecutor);\n"
)
MODELS_HOOK = (
    "      ResourceManager manager = currentReload.resourceManager();\n"
    "      // VBV_CIT: a reload replaces the packs; scan here so the first item render does not.\n"
    f"      {CIT}.reload(manager);\n"
    "      CompletableFuture<EntityModelSet> entityModelSet = CompletableFuture.supplyAsync(EntityModelSet::vanilla, taskExecutor);\n"
)

STATE = "net/minecraft/client/renderer/item/ItemStackRenderState.java"
STATE_ANCHOR = (
    "   public void clear() {\n"
    "      this.displayContext = ItemDisplayContext.NONE;\n"
)
STATE_HOOK = (
    "   // VBV_CIT: replace the sprite of every quad in the active layers, keeping geometry and\n"
    "   // tint. Used after an OptiFine CIT rule matched the stack that was just baked.\n"
    "   public void vbvCitRemap(final java.util.function.UnaryOperator<BakedQuad> remap) {\n"
    "      for (int i = 0; i < this.activeLayerCount; i++) {\n"
    "         List<BakedQuad> quads = this.layers[i].prepareQuadList();\n"
    "         for (int j = 0; j < quads.size(); j++) {\n"
    "            quads.set(j, remap.apply(quads.get(j)));\n"
    "         }\n"
    "      }\n"
    "   }\n"
    "\n"
    "   public void clear() {\n"
    "      this.displayContext = ItemDisplayContext.NONE;\n"
)

# 26.4.1: a layer keeps an ItemQuads record (all/solid/translucent BakedQuad lists) instead of a
# mutable quad list, and BakedQuad lives in net.minecraft.client.resources.model.geometry.
STATE_HOOK_26_4 = (
    "   // VBV_CIT: replace the sprite of every quad in the active layers, keeping geometry and\n"
    "   // tint. Used after an OptiFine CIT rule matched the stack that was just baked.\n"
    "   public void vbvCitRemap(final java.util.function.UnaryOperator<net.minecraft.client.resources.model.geometry.BakedQuad> remap) {\n"
    "      for (int i = 0; i < this.activeLayerCount; i++) {\n"
    "         var quads = this.layers[i].quads;\n"
    "         if (quads.isEmpty()) {\n"
    "            continue;\n"
    "         }\n"
    "         java.util.ArrayList<net.minecraft.client.resources.model.geometry.BakedQuad> changed = new java.util.ArrayList<>(quads.all().size());\n"
    "         for (var quad : quads.all()) {\n"
    "            changed.add(remap.apply(quad));\n"
    "         }\n"
    "         this.layers[i].setQuads(net.minecraft.client.resources.model.geometry.ItemQuads.split(changed));\n"
    "      }\n"
    "   }\n"
    "\n"
    "   public void clear() {\n"
    "      this.displayContext = ItemDisplayContext.NONE;\n"
)

EDITS = [
    (RESOLVER, RESOLVER_ANCHOR, RESOLVER_HOOK, "item model override"),
    (STATE, STATE_ANCHOR, STATE_HOOK, "quad sprite remap"),
    (MODELS, MODELS_ANCHOR, MODELS_HOOK, "reload invalidation"),
]

if (JAVA / "com" / "mojang" / "renderpearl").is_dir():
    EDITS = [
        (RESOLVER, RESOLVER_ANCHOR, RESOLVER_HOOK, "item model override"),
        (STATE, STATE_ANCHOR, STATE_HOOK_26_4, "quad sprite remap"),
        (MODELS, MODELS_ANCHOR, MODELS_HOOK, "reload invalidation"),
    ]

files = {}
for rel, anchor, replacement, label in EDITS:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing")
    if rel not in files:
        files[rel] = path.read_text(encoding="utf-8")

already = [rel for rel, text in files.items() if MARKER in text]
if already and len(already) == len(files):
    print("[VBV CIT] hooks already present")
    raise SystemExit(0)
if already:
    raise SystemExit(
        "::error::VBV CIT hooks are partly applied (" + ", ".join(sorted(already))
        + "); refusing to continue"
    )

for rel, anchor, replacement, label in EDITS:
    count = files[rel].count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::VBV CIT hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
        )

pending = {}
for rel, anchor, replacement, label in EDITS:
    text = pending.get(rel, files[rel])
    pending[rel] = text.replace(anchor, replacement, 1)

for rel, text in pending.items():
    (JAVA / rel).write_text(text, encoding="utf-8")
print(f"[VBV CIT] installed {len(EDITS)} hooks in {len(pending)} files")
