package com.viaversion.viaversion.api.type.types;

import com.viaversion.viaversion.api.minecraft.codec.Ops;
import com.viaversion.viaversion.api.type.Type;
import com.viaversion.viaversion.api.type.Types;
import io.netty.buffer.ByteBuf;

/**
 * ViaVersion's {@code LongArrayType} for the browser build (VBV ViaVersion port, after Incari's
 * {@code TLongArrayType}). Via's own makes a byte-buffer {@code VarHandle} when the class loads,
 * for fast bulk writes; the browser has no VarHandles, so the class failed to load, and with it
 * {@code Types} and every join through Via that touches a long array: the 1.21.5+ chunk palettes
 * the game gets are long arrays. This one has the same methods and writes the same bytes, one long
 * at a time.
 */
public class LongArrayType extends Type<long[]> {

    /** The length of a prefixed array: written as a VarInt before it. */
    private static final int PREFIXED = -1;

    private final int length;

    /** An array prefixed with its length. */
    public LongArrayType() {
        this(PREFIXED);
    }

    /** An array of {@code length} longs, no prefix; -1 for a prefixed one. */
    public LongArrayType(int length) {
        super(long[].class);
        this.length = length;
    }

    @Override
    public long[] read(ByteBuf buffer) {
        int count = length == PREFIXED ? Types.VAR_INT.readPrimitive(buffer) : length;
        if (count < 0) {
            throw new IllegalArgumentException("Length " + count + " is negative");
        }
        if ((long) count * Long.BYTES > buffer.readableBytes()) {
            throw new IllegalArgumentException("Length " + count + " is larger than readable bytes");
        }
        return readFixedLength(buffer, count);
    }

    /** Reads {@code count} big-endian longs, no prefix. */
    public static long[] readFixedLength(ByteBuf buffer, int count) {
        long[] values = new long[count];
        for (int i = 0; i < count; i++) {
            values[i] = buffer.readLong();
        }
        return values;
    }

    @Override
    public void write(ByteBuf buffer, long[] values) {
        if (length == PREFIXED) {
            Types.VAR_INT.writePrimitive(buffer, values.length);
        } else if (values.length != length) {
            throw new IllegalArgumentException("Length does not match expected length");
        }
        writeFixedLength(buffer, values);
    }

    /** Writes {@code values} as big-endian longs, no prefix. */
    public static void writeFixedLength(ByteBuf buffer, long[] values) {
        // One growth for the lot, not one per long: chunk palettes run to hundreds.
        buffer.ensureWritable(values.length * Long.BYTES);
        for (long value : values) {
            buffer.writeLong(value);
        }
    }

    @Override
    public void write(Ops ops, long[] values) {
        ops.writeLongs(values);
    }
}
