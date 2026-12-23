package com.melonman106.vbvclient.mods;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;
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
 * Offers every mod that was registered at startup as a required resource pack. They sit above the game's own assets
 * and below the player's own packs, in mod-id order, so a later mod overrides an earlier one and a player's pack still
 * overrides them all. Which mods exist is decided at startup (see {@link ModBootstrap}), so this never reads the
 * library of imported files: a mod that was just imported or switched off changes nothing until the next restart.
 */
public final class ModPackSource implements RepositorySource {
    public static final String ID_PREFIX = "vbvuser_mods/";

    private static final PackSource MOD_SOURCE = PackSource.create(
        name -> Component.translatable("pack.nameAndSource", name, Component.literal("Mod")).withStyle(ChatFormatting.GRAY), true);

    @Override
    public void loadPacks(Consumer<Pack> result) {
        List<ModPackage> packages = new ArrayList<>(ModBootstrap.loaded());
        packages.sort(Comparator.comparing(pkg -> pkg.manifest.id));
        for (int index = 0; index < packages.size(); index++) {
            ModPackage pkg = packages.get(index);
            try {
                Pack pack = create(pkg, packId(index, pkg.manifest.id));
                if (pack != null) result.accept(pack);
            } catch (Throwable t) {
                System.err.println("[VBV mods] " + pkg.manifest.id + " could not be offered as a resource pack: " + t);
            }
        }
    }

    /** The pack id the repository gives a loaded mod, or null when that mod is not loaded. */
    public static String packIdFor(String modId) {
        if (modId == null) return null;
        List<ModPackage> packages = new ArrayList<>(ModBootstrap.loaded());
        packages.sort(Comparator.comparing(pkg -> pkg.manifest.id));
        for (int index = 0; index < packages.size(); index++) {
            if (packages.get(index).manifest.id.equals(modId)) {
                return packId(index, modId);
            }
        }
        return null;
    }

    /** One place builds the repository id so the pack source and the Mods screen lookup always agree. */
    private static String packId(int index, String modId) {
        return ID_PREFIX + String.format(Locale.ROOT, "%04d", index) + "/" + modId;
    }

    private static Pack create(ModPackage pkg, String locationId) {
        Map<String, byte[]> assets = ModAssets.build(pkg);
        Map<String, byte[]> rootFiles = pkg.rootFiles();
        byte[] meta = ModAssets.packMeta(pkg, SharedConstants.RESOURCE_PACK_FORMAT_MAJOR);
        PackLocationInfo location = new PackLocationInfo(
            locationId, Component.literal(pkg.manifest.name), MOD_SOURCE, Optional.empty());
        Pack.ResourcesSupplier supplier = new Pack.ResourcesSupplier() {
            @Override
            public PackMetadataResources openMetadata(PackLocationInfo info) {
                return new ModPackResources(info, assets, rootFiles, meta, pkg.icon);
            }

            @Override
            public Stream<PackResources> openResources(PackLocationInfo info, Pack.Metadata metadata) {
                return Stream.of(new ModPackResources(info, assets, rootFiles, meta, pkg.icon));
            }
        };
        // Required fixed bottom pack: VBVPackPriority keeps vanilla below bundled packs, bundled
        // packs below these imported mods, and ordinary player packs above all of them.
        return Pack.readMetaAndCreate(location, supplier, PackType.CLIENT_RESOURCES, new PackSelectionConfig(true, Pack.Position.BOTTOM, true));
    }
}
