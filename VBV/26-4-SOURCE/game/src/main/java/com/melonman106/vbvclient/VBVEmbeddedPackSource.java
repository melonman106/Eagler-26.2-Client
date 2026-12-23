package com.melonman106.vbvclient;

import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackMetadataResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.RepositorySource;

/**
 * Offers every bundled resource pack as a required fixed bottom pack. Disabled packs stay in the
 * list with no exposed resources so re-enabling one never changes its priority. The location id
 * prefix marks the bundled layer and its zero-padded rank; {@link VBVPackPriority} keeps the
 * layers in low-to-high priority order: vanilla base, bundled packs, imported mod packs and
 * ordinary resource packs, so players can override bundled assets. Later bundled entries keep a
 * higher priority through the rank prefix.
 */
public final class VBVEmbeddedPackSource implements RepositorySource {
    public static final String ID_PREFIX = "vbvpack/";
    private static final PackSource BUNDLED_SOURCE = PackSource.create(
        name -> Component.translatable("pack.nameAndSource", name, Component.literal("VBV pack")).withStyle(ChatFormatting.GRAY), true);

    private static Map<String, byte[]> hostedAssets() {
        try {
            Supplier<Map<String, byte[]>> supplier = EaglerHosted.webAssetMapSupplier;
            return supplier == null ? null : supplier.get();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public void loadPacks(Consumer<Pack> result) {
        Map<String, byte[]> assets = hostedAssets();
        if (assets == null) return;
        VBVEmbeddedPack[] packs = VBVEmbeddedPacks.all();
        for (int index = 0; index < packs.length; index++) {
            VBVEmbeddedPack descriptor = packs[index];
            if (descriptor == null) continue;
            boolean enabled = VBVEmbeddedPacks.isEnabled(descriptor.id());
            String rank = String.format(Locale.ROOT, "%03d", index);
            try {
                Pack pack = create(descriptor, assets, ID_PREFIX + rank + "/" + descriptor.id(), enabled);
                if (pack != null) result.accept(pack);
            } catch (Throwable t) {
                System.err.println("[VBV packs] " + descriptor.id() + " could not be offered as a resource pack: " + t);
            }
        }
    }

    private static Pack create(VBVEmbeddedPack descriptor, Map<String, byte[]> assets, String locationId, boolean enabled) {
        Map<String, byte[]> files = enabled
            ? VBVEmbeddedPackResources.loadFiles(descriptor.id(), assets)
            : Collections.emptyMap();
        if (enabled && files.isEmpty()) {
            System.err.println("[VBV packs] " + descriptor.id() + " has no embedded resources; skipping");
            return null;
        }
        byte[] meta = packMeta(descriptor);
        byte[] icon = VBVEmbeddedPackResources.loadIcon(descriptor.id(), assets);
        PackLocationInfo location = new PackLocationInfo(
            locationId, Component.literal(descriptor.name()), BUNDLED_SOURCE, Optional.empty());
        Pack.ResourcesSupplier supplier = new Pack.ResourcesSupplier() {
            @Override
            public PackMetadataResources openMetadata(PackLocationInfo info) {
                return new VBVEmbeddedPackResources(info, files, meta, icon);
            }

            @Override
            public Stream<PackResources> openResources(PackLocationInfo info, Pack.Metadata metadata) {
                return Stream.of(new VBVEmbeddedPackResources(info, files, meta, icon));
            }
        };
        return Pack.readMetaAndCreate(location, supplier, PackType.CLIENT_RESOURCES,
            new PackSelectionConfig(true, Pack.Position.BOTTOM, true));
    }

    private static byte[] packMeta(VBVEmbeddedPack descriptor) {
        JsonObject pack = new JsonObject();
        pack.addProperty("description", descriptor.description() == null || descriptor.description().isBlank()
            ? descriptor.name() + " (bundled VBV resource pack)" : descriptor.description());
        pack.addProperty("min_format", 65);
        pack.addProperty("max_format", Math.max(65, SharedConstants.RESOURCE_PACK_FORMAT_MAJOR));
        JsonObject root = new JsonObject();
        root.add("pack", pack);
        return root.toString().getBytes(StandardCharsets.UTF_8);
    }
}
