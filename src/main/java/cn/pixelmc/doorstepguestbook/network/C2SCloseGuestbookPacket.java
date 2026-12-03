package cn.pixelmc.doorstepguestbook.network;

import cn.pixelmc.doorstepguestbook.blockentity.GuestbookBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record C2SCloseGuestbookPacket(BlockPos pos) {
    public static void encode(C2SCloseGuestbookPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
    }

    public static C2SCloseGuestbookPacket decode(FriendlyByteBuf buf) {
        return new C2SCloseGuestbookPacket(buf.readBlockPos());
    }

    public static void handle(C2SCloseGuestbookPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer player = ctx.get().getSender();
        if (player != null && player.distanceToSqr(msg.pos.getCenter()) <= 100.0) {
            if (player.level().getBlockEntity(msg.pos) instanceof GuestbookBlockEntity be) {
                be.closeForPlayer(player);
            }
        }
        ctx.get().setPacketHandled(true);
    }
}
