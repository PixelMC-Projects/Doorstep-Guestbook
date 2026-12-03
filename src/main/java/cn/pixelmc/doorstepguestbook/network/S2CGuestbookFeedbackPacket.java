package cn.pixelmc.doorstepguestbook.network;

import cn.pixelmc.doorstepguestbook.client.ClientSetup;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record S2CGuestbookFeedbackPacket(BlockPos pos, Kind kind, String detail) {
    public enum Kind {
        ENTRY_ADDED,
        SETTINGS_SAVED,
        UPDATED,
        CLOSED,
        COOLDOWN,
        EMPTY_OR_FULL,
        NO_PERMISSION
    }

    public static void encode(S2CGuestbookFeedbackPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.kind);
        buf.writeUtf(msg.detail == null ? "" : msg.detail, 64);
    }

    public static S2CGuestbookFeedbackPacket decode(FriendlyByteBuf buf) {
        return new S2CGuestbookFeedbackPacket(
                buf.readBlockPos(), buf.readEnum(Kind.class), buf.readUtf(64));
    }

    public static void handle(S2CGuestbookFeedbackPacket msg, Supplier<NetworkEvent.Context> ctx) {
        DistExecutor.unsafeRunWhenOn(
                Dist.CLIENT, () -> () -> ClientSetup.handleFeedbackPacket(msg));
        ctx.get().setPacketHandled(true);
    }
}
