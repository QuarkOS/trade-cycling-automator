package dev.quarkos.villagerreroller.net;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;

/** Channel id shared by the pre-1.20.5 packet APIs. */
public final class RerollIds {
    private static final byte[] EMPTY = new byte[0];

    private RerollIds() {
    }

    public static Identifier channel() {
        //? if <1.21 {
        /*return new Identifier(RerollCodec.NAMESPACE, RerollCodec.PATH);
        *///?} else {
        return Identifier.fromNamespaceAndPath(RerollCodec.NAMESPACE, RerollCodec.PATH);
        //?}
    }

    public static FriendlyByteBuf write(byte[] data) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(data.length));
        buf.writeBytes(data);
        return buf;
    }

    public static byte[] read(FriendlyByteBuf buf) {
        int readable = buf.readableBytes();
        if (readable <= 0) {
            return EMPTY;
        }
        if (readable > RerollCodec.MAX_BYTES) {
            buf.skipBytes(readable);
            return EMPTY;
        }
        byte[] data = new byte[readable];
        buf.readBytes(data);
        return data;
    }
}
