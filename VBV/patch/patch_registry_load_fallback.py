#!/usr/bin/env python3
"""Keep an unloadable server registry from killing the connection while the client configures.

During the configuration phase the server sends its synchronized registries (biomes, dimension types, enchantments,
damage types, ...) and RegistryDataCollector.loadNewElementsAndTags() loads them. Vanilla wraps any failure in a crash
report titled "Network Registry Load" and throws a ReportedException, which the game shows as
"Internal Exception: net.minecraft.ReportedException: Network Registry Load".

A first attempt that fails is retried with this client's own game data: every entry the client has a file for is read
from its data packs instead of the server's payload, while entries it does not have keep the server's payload and the
tags still come from the server. The client's built-in vanilla data pack is opened directly, so the retry does not
depend on the packs the server happened to name. Entries this client cannot load from either source are skipped and the
load is retried, so one bad datapack entry cannot end the connection. Dimension types, biomes and chat types are never
given up: if they cannot be loaded the client disconnects with the readable message instead of joining into a crash.

If the registry data still cannot be loaded, the client disconnects with a normal, readable message rather than an
internal exception, and a missing tag during the data component update no longer ends the connection either.

Exact-once edits in two files:
* RegistryDataCollector: helpers that open the client's own data and retry without unloadable elements, the try/catch
  that uses them, and a guarded component update.
* ClientConfigurationPacketListenerImpl: a known-pack manager that cannot be read or opened falls back to the client's
  own data, and a remaining registry failure becomes a readable disconnect.
"""
from pathlib import Path
import sys

HELPER_MARKER = "VBV_NETWORK_REGISTRY_FALLBACK_HELPER"
LOCAL_MARKER = "VBV_NETWORK_REGISTRY_FALLBACK_LOCAL"
LOAD_MARKER = "VBV_NETWORK_REGISTRY_FALLBACK_LOAD"
COMPONENTS_MARKER = "VBV_NETWORK_REGISTRY_COMPONENTS"
KNOWN_PACKS_MARKER = "VBV_NETWORK_REGISTRY_KNOWN_PACKS"
PACKS_MARKER = "VBV_NETWORK_REGISTRY_PACKS"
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
    "   // " + HELPER_MARKER + "\n"
    "   private static final java.util.List<ResourceKey<? extends Registry<?>>> REQUIRED_GAME_REGISTRIES =\n"
    "      java.util.List.<ResourceKey<? extends Registry<?>>>of(\n"
    "         net.minecraft.core.registries.Registries.DIMENSION_TYPE,\n"
    "         net.minecraft.core.registries.Registries.BIOME,\n"
    "         net.minecraft.core.registries.Registries.CHAT_TYPE\n"
    "      );\n"
    "\n"
    "   private static net.minecraft.server.packs.resources.CloseableResourceManager openThisClientsGameData() {\n"
    "      try {\n"
    "         net.minecraft.server.packs.repository.PackRepository repository =\n"
    "            net.minecraft.server.packs.repository.ServerPacksSource.createVanillaTrustedRepository();\n"
    "         repository.reload();\n"
    "         if (repository.isAvailable(\"vanilla\")) {\n"
    "            repository.setSelected(java.util.List.of(\"vanilla\"));\n"
    "         } else {\n"
    "            repository.setSelected(repository.getAvailablePacks().stream().map(net.minecraft.server.packs.repository.Pack::getId).toList());\n"
    "         }\n"
    "         return new net.minecraft.server.packs.resources.MultiPackResourceManager(\n"
    "            net.minecraft.server.packs.PackType.SERVER_DATA, repository.openAllSelected()\n"
    "         );\n"
    "      } catch (RuntimeException openFailure) {\n"
    "         LOGGER.warn(\"Could not open this client's own game data\", openFailure);\n"
    "         return null;\n"
    "      }\n"
    "   }\n"
    "\n"
    "   private static java.util.Set<String> unloadableElements(\n"
    "      final Throwable failure, final RegistryDataCollector.ContentsCollector received\n"
    "   ) {\n"
    "      StringBuilder details = new StringBuilder();\n"
    "      for (Throwable cause = failure; cause != null; cause = cause.getCause()) {\n"
    "         if (cause instanceof ReportedException reported) {\n"
    "            details.append('\\n').append(reported.getReport().getDetails());\n"
    "         }\n"
    "         if (cause.getCause() == cause) {\n"
    "            break;\n"
    "         }\n"
    "      }\n"
    "      String report = details.toString();\n"
    "      java.util.Set<String> found = new java.util.HashSet<>();\n"
    "      received.elements.forEach((registryKey, entries) -> {\n"
    "         String prefix = registryKey.identifier() + \"/\";\n"
    "         for (RegistrySynchronization.PackedRegistryEntry entry : entries) {\n"
    "            String token = prefix + entry.id() + \": \";\n"
    "            if (report.contains(token)) {\n"
    "               found.add(prefix + entry.id());\n"
    "            }\n"
    "         }\n"
    "      });\n"
    "      return found;\n"
    "   }\n"
    "\n"
    "   private static boolean isRequiredRegistryElement(final String element) {\n"
    "      for (ResourceKey<? extends Registry<?>> required : REQUIRED_GAME_REGISTRIES) {\n"
    "         if (element.startsWith(required.identifier() + \"/\")) {\n"
    "            return true;\n"
    "         }\n"
    "      }\n"
    "      return false;\n"
    "   }\n"
    "\n"
    "   private RegistryAccess loadFromThisClientsData(\n"
    "      final ResourceProvider source, final RegistryDataCollector.ContentsCollector received,\n"
    "      final boolean tagsAndComponentsForSynchronizedRegistriesOnly, final java.util.Set<String> skip\n"
    "   ) {\n"
    "      // " + LOCAL_MARKER + ": entries this client has a file for are read from its own data packs, entries it does\n"
    "      // not have keep the server's payload, and the tags stay the server's. Elements that failed to load are skipped\n"
    "      // by the caller. Dimension types, biomes and chat types must survive, or the join would fail later instead.\n"
    "      RegistryDataCollector.ContentsCollector local = new RegistryDataCollector.ContentsCollector();\n"
    "      received.elements.forEach((registryKey, entries) -> {\n"
    "         net.minecraft.resources.FileToIdConverter converter = net.minecraft.resources.FileToIdConverter.registry(registryKey);\n"
    "         String registryId = registryKey.identifier().toString();\n"
    "         List<RegistrySynchronization.PackedRegistryEntry> kept = new ArrayList<>(entries.size());\n"
    "         for (RegistrySynchronization.PackedRegistryEntry entry : entries) {\n"
    "            if (skip.contains(registryId + \"/\" + entry.id())) {\n"
    "               continue;\n"
    "            }\n"
    "            boolean haveLocally = source.getResource(converter.idToFile(entry.id())).isPresent();\n"
    "            kept.add(\n"
    "               haveLocally\n"
    "                  ? new RegistrySynchronization.PackedRegistryEntry(entry.id(), java.util.Optional.empty())\n"
    "                  : entry\n"
    "            );\n"
    "         }\n"
    "         if (!kept.isEmpty()) {\n"
    "            local.append(registryKey, kept);\n"
    "         }\n"
    "      });\n"
    "      if (local.elements.isEmpty()) {\n"
    "         throw new IllegalStateException(\"This client has no local copy of the server's registry data\");\n"
    "      }\n"
    "      for (ResourceKey<? extends Registry<?>> required : REQUIRED_GAME_REGISTRIES) {\n"
    "         if (!local.elements.containsKey(required)) {\n"
    "            throw new IllegalStateException(\n"
    "               \"This client could not load \" + required.identifier() + \" from the server's registry data\"\n"
    "            );\n"
    "         }\n"
    "      }\n"
    "      return this.loadNewElementsAndTags(source, local, tagsAndComponentsForSynchronizedRegistriesOnly);\n"
    "   }\n"
    "\n"
    "   private RegistryAccess recoverRegistryLoad(\n"
    "      final ResourceProvider knownDataSource, final RegistryDataCollector.ContentsCollector received,\n"
    "      final boolean tagsAndComponentsForSynchronizedRegistriesOnly\n"
    "   ) {\n"
    "      net.minecraft.server.packs.resources.CloseableResourceManager ownData = openThisClientsGameData();\n"
    "      try {\n"
    "         ResourceProvider source = location -> {\n"
    "            java.util.Optional<net.minecraft.server.packs.resources.Resource> known = knownDataSource.getResource(location);\n"
    "            return known.isPresent() || ownData == null ? known : ownData.getResource(location);\n"
    "         };\n"
    "         java.util.Set<String> skip = new java.util.HashSet<>();\n"
    "         RuntimeException lastFailure = null;\n"
    "         for (int attempt = 0; attempt < 6; attempt++) {\n"
    "            try {\n"
    "               return this.loadFromThisClientsData(source, received, tagsAndComponentsForSynchronizedRegistriesOnly, skip);\n"
    "            } catch (RuntimeException failure) {\n"
    "               lastFailure = failure;\n"
    "               java.util.Set<String> failed = unloadableElements(failure, received);\n"
    "               failed.removeAll(skip);\n"
    "               if (failed.isEmpty()) {\n"
    "                  break;\n"
    "               }\n"
    "               if (failed.stream().anyMatch(RegistryDataCollector::isRequiredRegistryElement)) {\n"
    "                  // A dimension type, biome or chat type cannot be loaded. Joining without one would fail later,\n"
    "                  // so the readable disconnect is used instead of a registry the play phase cannot use.\n"
    "                  break;\n"
    "               }\n"
    "               LOGGER.warn(\"Skipping {} registry element(s) this client cannot load and retrying\", failed.size());\n"
    "               skip.addAll(failed);\n"
    "            }\n"
    "         }\n"
    "         if (lastFailure != null) {\n"
    "            throw lastFailure;\n"
    "         }\n"
    "         throw new IllegalStateException(\"This client has no local copy of the server's registry data\");\n"
    "      } finally {\n"
    "         if (ownData != null) {\n"
    "            ownData.close();\n"
    "         }\n"
    "      }\n"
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
    "            // " + LOAD_MARKER + ": the server's entries could not be read from their network payloads. Rebuild the\n"
    "            // registries from this client's own data packs, keeping the server's tags, so the connection can continue.\n"
    "            LOGGER.error(\"Could not load the server's registry data; rebuilding it from this client's own game data\", loadFailure);\n"
    "            registries = this.recoverRegistryLoad(knownDataSource, this.contentsCollector, tagsAndComponentsForSynchronizedRegistriesOnly);\n"
    "         }\n"
    "      } else {\n"
)

components_anchor = (
    "      RegistryAccess.Frozen frozenRegistries = registries.freeze();\n"
    "      updateComponents(frozenRegistries, !tagsAndComponentsForSynchronizedRegistriesOnly);\n"
    "      return frozenRegistries;\n"
)

components = (
    "      RegistryAccess.Frozen frozenRegistries = registries.freeze();\n"
    "      try {\n"
    "         updateComponents(frozenRegistries, !tagsAndComponentsForSynchronizedRegistriesOnly);\n"
    "      } catch (RuntimeException componentFailure) {\n"
    "         String componentMessage = componentFailure.getMessage();\n"
    "         if (componentMessage == null || !componentMessage.startsWith(\"Missing tag\")) {\n"
    "            throw componentFailure;\n"
    "         }\n"
    "         // " + COMPONENTS_MARKER + ": a component this client cannot build because a tag is missing no longer ends\n"
    "         // the connection; the affected components keep their defaults instead.\n"
    "         LOGGER.error(\"Could not update the data components from the server's registry data; keeping the defaults\", componentFailure);\n"
    "      }\n"
    "      return frozenRegistries;\n"
)

known_packs_anchor = (
    "   @Override\n"
    "   public void handleSelectKnownPacks(final ClientboundSelectKnownPacks packet) {\n"
    "      PacketUtils.ensureRunningOnSameThread(packet, this, this.minecraft.packetProcessor());\n"
    "      if (this.knownPacks == null) {\n"
    "         this.knownPacks = new KnownPacksManager();\n"
    "      }\n"
    "\n"
    "      List<KnownPack> selected = this.knownPacks.trySelectingPacks(packet.knownPacks());\n"
    "      this.send(new ServerboundSelectKnownPacks(selected));\n"
    "   }\n"
)

known_packs = (
    "   @Override\n"
    "   public void handleSelectKnownPacks(final ClientboundSelectKnownPacks packet) {\n"
    "      PacketUtils.ensureRunningOnSameThread(packet, this, this.minecraft.packetProcessor());\n"
    "      try {\n"
    "         if (this.knownPacks == null) {\n"
    "            this.knownPacks = new KnownPacksManager();\n"
    "         }\n"
    "\n"
    "         List<KnownPack> selected = this.knownPacks.trySelectingPacks(packet.knownPacks());\n"
    "         this.send(new ServerboundSelectKnownPacks(selected));\n"
    "      } catch (RuntimeException packFailure) {\n"
    "         // " + KNOWN_PACKS_MARKER + ": this client cannot read its own known packs. Tell the server that nothing\n"
    "         // matched so it sends the full registry payloads, and let the registry fallback open the local data itself.\n"
    "         LOGGER.warn(\"Could not read this client's known packs; asking the server for its full registry data\", packFailure);\n"
    "         this.knownPacks = null;\n"
    "         this.send(new ServerboundSelectKnownPacks(List.of()));\n"
    "      }\n"
    "   }\n"
)

packs_anchor = (
    "   private <T> T runWithResources(final Function<ResourceProvider, T> operation) {\n"
    "      if (this.knownPacks == null) {\n"
    "         return operation.apply(ResourceProvider.EMPTY);\n"
    "      }\n"
    "\n"
    "      try (CloseableResourceManager manager = this.knownPacks.createResourceManager()) {\n"
    "         return operation.apply(manager);\n"
    "      }\n"
    "   }\n"
)

packs = (
    "   private <T> T runWithResources(final Function<ResourceProvider, T> operation) {\n"
    "      if (this.knownPacks == null) {\n"
    "         return operation.apply(ResourceProvider.EMPTY);\n"
    "      }\n"
    "\n"
    "      CloseableResourceManager manager;\n"
    "      try {\n"
    "         manager = this.knownPacks.createResourceManager();\n"
    "      } catch (RuntimeException openFailure) {\n"
    "         // " + PACKS_MARKER + ": the packs the server named cannot be opened here, so the registry load falls back\n"
    "         // to this client's own game data instead of failing before it can even start.\n"
    "         LOGGER.warn(\"Could not open the packs the server named; using this client's own game data only\", openFailure);\n"
    "         return operation.apply(ResourceProvider.EMPTY);\n"
    "      }\n"
    "      try {\n"
    "         return operation.apply(manager);\n"
    "      } finally {\n"
    "         manager.close();\n"
    "      }\n"
    "   }\n"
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
    "         // " + DISCONNECT_MARKER + ": a registry load this client cannot recover from is a normal disconnect with a\n"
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
    (COLLECTOR, COMPONENTS_MARKER, components_anchor, components),
    (LISTENER, KNOWN_PACKS_MARKER, known_packs_anchor, known_packs),
    (LISTENER, PACKS_MARKER, packs_anchor, packs),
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

print(f"[VBV registry fallback] patched {len(changed)} file(s): a failed network registry load is rebuilt from the client's own data")
