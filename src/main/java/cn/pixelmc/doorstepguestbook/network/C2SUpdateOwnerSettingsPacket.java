package cn.pixelmc.doorstepguestbook.network;

import cn.pixelmc.doorstepguestbook.blockentity.GuestbookBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record C2SUpdateOwnerSettingsPacket(
        BlockPos pos, String title, String welcomeMessage, boolean acceptingMessages) {

    public static void encode(C2SUpdateOwnerSettingsPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeUtf(msg.title == null ? "" : msg.title, 64);
        buf.writeUtf(msg.welcomeMessage == null ? "" : msg.welcomeMessage, 512);
        buf.writeBoolean(msg.acceptingMessages);
    }

    public static C2SUpdateOwnerSettingsPacket decode(FriendlyByteBuf buf) {
        return new C2SUpdateOwnerSettingsPacket(
                buf.readBlockPos(), buf.readUtf(64), buf.readUtf(512), buf.readBoolean());
    }

    public static void handle(
            C2SUpdateOwnerSettingsPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPlayer player = ctx.get().getSender();
        if (player != null && player.distanceToSqr(msg.pos.getCenter()) <= 64.0) {
            if (player.level().getBlockEntity(msg.pos) instanceof GuestbookBlockEntity be) {
                be.handleUpdateOwnerSettings(
                        player, msg.title, msg.welcomeMessage, msg.acceptingMessages);
            }
        }
        ctx.get().setPacketHandled(true);
    }
}
