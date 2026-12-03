package cn.pixelmc.doorstepguestbook.network;

import cn.pixelmc.doorstepguestbook.blockentity.GuestbookBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

public record C2SManageEntryPacket(
        BlockPos pos, UUID entryId, GuestbookBlockEntity.EntryAction action) {

    public static void encode(C2SManageEntryPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeUUID(msg.entryId);
        buf.writeEnum(msg.action);
    }

    public static C2SManageEntryPacket decode(FriendlyByteBuf buf) {
        return new C2SManageEntryPacket(
                buf.readBlockPos(),
                buf.readUUID(),
                buf.readEnum(GuestbookBlockEntity.EntryAction.class));
    }

    public static void handle(C2SManageEntryPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer player = ctx.get().getSender();
        if (player != null && player.distanceToSqr(msg.pos.getCenter()) <= 64.0) {
            if (player.level().getBlockEntity(msg.pos) instanceof GuestbookBlockEntity be) {
                be.handleManageEntry(player, msg.entryId, msg.action);
            }
        }
        ctx.get().setPacketHandled(true);
    }
}
