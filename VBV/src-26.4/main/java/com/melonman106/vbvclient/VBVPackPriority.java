package com.melonman106.vbvclient;

import com.melonman106.vbvclient.mods.ModPackSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.server.packs.repository.Pack;

/**
 * Enforces the resource-pack layering for VBV packs.
 *
 * <p>Repository order runs from lowest to highest priority. The base {@code vanilla} pack stays
 * first, VBV's bundled and imported-mod packs come next in rank order, and every other selected
 * resource pack comes last so ordinary packs such as Small Tools override VBV assets. Repositories
 * without VBV packs, including data-pack repositories, are left unchanged.</p>
 */
public final class VBVPackPriority {
    private static final String BASE_PACK_ID = "vanilla";

    private VBVPackPriority() {}

    public static void enforce(List<Pack> selected) {
        boolean hasVbvPack = false;
        for (Pack pack : selected) {
            if (isVbvPack(pack)) {
                hasVbvPack = true;
                break;
            }
        }
        if (!hasVbvPack) return;

        List<Pack> vanillaBase = new ArrayList<>();
        List<Pack> vbvPacks = new ArrayList<>();
        List<Pack> ordinaryPacks = new ArrayList<>();
        for (Pack pack : selected) {
            if (BASE_PACK_ID.equals(pack.getId())) {
                vanillaBase.add(pack);
            } else if (isVbvPack(pack)) {
                vbvPacks.add(pack);
            } else {
                ordinaryPacks.add(pack);
            }
        }
        vbvPacks.sort(Comparator.comparing(Pack::getId));
        selected.clear();
        selected.addAll(vanillaBase);
        selected.addAll(vbvPacks);
        selected.addAll(ordinaryPacks);
    }

    private static boolean isVbvPack(Pack pack) {
        String id = pack.getId();
        return id.startsWith(VBVEmbeddedPackSource.ID_PREFIX) || id.startsWith(ModPackSource.ID_PREFIX);
    }
}
