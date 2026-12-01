#!/usr/bin/env python3
"""Keep an unloadable server registry from killing the connection while the client configures.

During the configuration phase the server sends its synchronized registries (biomes, dimension types, enchantments,
damage types, ...) and RegistryDataCollector.loadNewElementsAndTags() loads them. Vanilla wraps any failure in a crash
report titled "Network Registry Load" and throws a ReportedException, which the game shows as
"Internal Exception: net.minecraft.ReportedException: Network Registry Load".

A first attempt that fails is retried with the same element ids: entries this client already has a file for are read
from its own data packs, entries it does not have keep the server's payload, and the tags still come from the server.
The registries the play phase gets are complete (the client's own registry data is the same data it uses in
singleplayer), so the join can go on instead of dying. If that retry fails too, the client disconnects with a normal,
readable message rather than an internal exception.

Three exact-once edits:
* RegistryDataCollector: an added loadFromKnownData() helper, and the try/catch that uses it.
* ClientConfigurationPacketListenerImpl: turn a remaining registry failure into a readable disconnect.
"""
from pathlib import Path
import sys

HELPER_MARKER = "VBV_NETWORK_REGISTRY_FALLBACK_HELPER"
LOAD_MARKER = "VBV_NETWORK_REGISTRY_FALLBACK_LOAD"
DISCONNECT_MARKER = "VBV_NETWORK_REGISTRY_DISCONNECT"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"
COLLECTOR = JAVA / "net" / "minecraft" / "client" / "multiplayer" / "RegistryDataCollector.java"
LISTENER = JAVA / "net" / "minecraft" / "client" / "multiplayer" / "ClientConfigurationPacketListenerImpl.java"
for path in (COLLECTOR, LISTENER):
    if not path.is_file():
        raise SystemExit(f"::error::{path.name} is missing: {path}")

helper_anchor = "   public RegistryAccess.Frozen collectGameRegistries(\n"

helper = (
    "   private RegistryAccess loadFromKnownData(\n"
    "      final ResourceProvider knownDataSource, final RegistryDataCollector.ContentsCollector received,\n"
    "      final boolean tagsAndComponentsForSynchronizedRegistriesOnly\n"
    "   ) {\n"
    f"      // {HELPER_MARKER}: entries this client has a file for are read from its own data packs; entries it does not\n"
    "      // have keep the server's payload. The tags still come from the server (this.tagCollector).\n"
    "      RegistryDataCollector.ContentsCollector local = new RegistryDataCollector.ContentsCollector();\n"
    "      received.elements.forEach((registryKey, entries) -> {\n"
    "         net.minecraft.resources.FileToIdConverter converter = net.minecraft.resources.FileToIdConverter.registry(registryKey);\n"
    "         List<RegistrySynchronization.PackedRegistryEntry> adjusted = new ArrayList<>(entries.size());\n"
    "         for (RegistrySynchronization.PackedRegistryEntry entry : entries) {\n"
    "            boolean haveLocally = knownDataSource.getResource(converter.idToFile(entry.id())).isPresent();\n"
    "            adjusted.add(\n"
    "               haveLocally ? new RegistrySynchronization.PackedRegistryEntry(entry.id(), java.util.Optional.empty()) : entry\n"
    "            );\n"
    "         }\n"
    "         local.append(registryKey, adjusted);\n"
    "      });\n"
    "      return this.loadNewElementsAndTags(knownDataSource, local, tagsAndComponentsForSynchronizedRegistriesOnly);\n"
    "   }\n"
    "\n"
)

load_anchor = (
    "      RegistryAccess registries;\n"
    "      if (this.contentsCollector != null) {\n"
    "         registries = this.loadNewElementsAndTags(knownDataSource, this.contentsCollector, tagsAndComponentsForSynchronizedRegistriesOnly);\n"
    "      } else {\n"
)

load = (
    "      RegistryAccess registries;\n"
    "      if (this.contentsCollector != null) {\n"
    "         try {\n"
    "            registries = this.loadNewElementsAndTags(knownDataSource, this.contentsCollector, tagsAndComponentsForSynchronizedRegistriesOnly);\n"
    "         } catch (RuntimeException loadFailure) {\n"
    f"            // {LOAD_MARKER}: the server's entries could not be read from their network payloads. Read them from\n"
    "            // this client's own data packs instead, keeping the server's tags, so the connection can continue.\n"
    "            LOGGER.error(\"Could not load the server's registry data; reading the entries from this client's data instead\", loadFailure);\n"
    "            registries = this.loadFromKnownData(knownDataSource, this.contentsCollector, tagsAndComponentsForSynchronizedRegistriesOnly);\n"
    "         }\n"
    "      } else {\n"
)

listener_anchor = (
    "      RegistryAccess.Frozen registries = this.runWithResources(\n"
    "         knownPacksProvider -> this.registryDataCollector\n"
    "            .collectGameRegistries(knownPacksProvider, this.receivedRegistries, this.connection.sharesRegistryObjectsWithServer())\n"
    "      );\n"
)

listener = (
    "      RegistryAccess.Frozen registries;\n"
    "      try {\n"
    "         registries = this.runWithResources(\n"
    "            knownPacksProvider -> this.registryDataCollector\n"
    "               .collectGameRegistries(knownPacksProvider, this.receivedRegistries, this.connection.sharesRegistryObjectsWithServer())\n"
    "         );\n"
    "      } catch (RuntimeException registryFailure) {\n"
    f"         // {DISCONNECT_MARKER}: a registry load this client cannot recover from is a normal disconnect with a\n"
    "         // readable reason, not an \"Internal Exception\" crash report.\n"
    "         LOGGER.error(\"Could not load this server's registry data\", registryFailure);\n"
    "         this.connection.disconnect(Component.literal(\n"
    "            \"This client could not load this server's registry data. Join a server with the same game data, or use a newer client.\"\n"
    "         ));\n"
    "         return;\n"
    "      }\n"
)

EDITS = (
    (COLLECTOR, HELPER_MARKER, helper_anchor, helper + helper_anchor),
    (COLLECTOR, LOAD_MARKER, load_anchor, load),
    (LISTENER, DISCONNECT_MARKER, listener_anchor, listener),
)

# Stage every edit before writing any file; fail closed on a missing or ambiguous anchor.
staged = {}
for path, marker, anchor, replacement in EDITS:
    text = staged.get(path)
    if text is None:
        text = path.read_text(encoding="utf-8")
    if marker in text:
        staged[path] = text
        continue
    count = text.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::{path.name}: anchor for {marker} matched {count} time(s); expected exactly 1"
        )
    staged[path] = text.replace(anchor, replacement, 1)

changed = [path for path, text in staged.items() if text != path.read_text(encoding="utf-8")]
for path in changed:
    path.write_text(staged[path], encoding="utf-8")

print(f"[VBV registry fallback] patched {len(changed)} file(s): a failed network registry load is rebuilt from local data")
