package cn.pixelmc.doorstepguestbook.network;

import cn.pixelmc.doorstepguestbook.blockentity.GuestbookBlockEntity;
import cn.pixelmc.doorstepguestbook.model.GuestbookStamp;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record C2SAddEntryPacket(BlockPos pos, String message, GuestbookStamp stamp) {
    public static void encode(C2SAddEntryPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeUtf(msg.message == null ? "" : msg.message, 512);
        buf.writeEnum(msg.stamp == null ? GuestbookStamp.NONE : msg.stamp);
    }

    public static C2SAddEntryPacket decode(FriendlyByteBuf buf) {
        return new C2SAddEntryPacket(
                buf.readBlockPos(), buf.readUtf(512), buf.readEnum(GuestbookStamp.class));
    }

    public static void handle(C2SAddEntryPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer player = ctx.get().getSender();
        if (player != null && player.distanceToSqr(msg.pos.getCenter()) <= 64.0) {
            if (player.level().getBlockEntity(msg.pos) instanceof GuestbookBlockEntity be) {
                be.handleAddEntry(player, msg.message, msg.stamp);
            }
        }
        ctx.get().setPacketHandled(true);
    }
}
