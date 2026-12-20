package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.protocol.DungeonLedger;
import com.mojang.serialization.Codec;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * World-saved dungeon data: token balances, selected difficulty, cleared difficulties, clears and lane assignments. The data lives under
 * {@code data/vbv_required_mods/dungeon.dat} in the overworld save. The JSON ledger is stored as a list of short
 * strings so no single NBT string reaches its 65,535-byte limit on a large server.
 */
public final class DungeonState extends SavedData {
    private static final int CHUNK_SIZE = 30_000;
    private static final Codec<DungeonState> CODEC = Codec.STRING.listOf().xmap(DungeonState::fromChunks, DungeonState::toChunks);
    public static final SavedDataType<DungeonState> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(VBVRequiredMods.MOD_ID, "dungeon"),
        DungeonState::new,
        CODEC,
        DataFixTypes.SAVED_DATA_MAP_DATA);

    private final DungeonLedger ledger;

    public DungeonState() {
        this(new DungeonLedger());
    }

    private DungeonState(DungeonLedger ledger) {
        this.ledger = ledger;
    }

    public DungeonLedger ledger() {
        return ledger;
    }

    private static DungeonState fromChunks(List<String> chunks) {
        return new DungeonState(DungeonLedger.fromJson(DungeonLedger.join(chunks)));
    }

    private List<String> toChunks() {
        return DungeonLedger.split(ledger.toJson(), CHUNK_SIZE);
    }
}
