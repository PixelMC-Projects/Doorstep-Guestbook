package cn.pixelmc.doorstepguestbook.network;

import cn.pixelmc.doorstepguestbook.client.ClientSetup;
import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record S2COpenGuestbookPacket(
        BlockPos pos,
        GuestbookStyle style,
        GuestbookWood wood,
        CompoundTag dataTag,
        boolean ownerOrAdmin,
        boolean allowVisitorDeleteOwn,
        int maxMessageLength,
        int maxWelcomeLength,
        int cooldownSecondsRemaining) {

    public static void encode(S2COpenGuestbookPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.style);
        buf.writeEnum(msg.wood);
        buf.writeNbt(msg.dataTag);
        buf.writeBoolean(msg.ownerOrAdmin);
        buf.writeBoolean(msg.allowVisitorDeleteOwn);
        buf.writeVarInt(msg.maxMessageLength);
        buf.writeVarInt(msg.maxWelcomeLength);
        buf.writeVarInt(msg.cooldownSecondsRemaining);
    }

    public static S2COpenGuestbookPacket decode(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        GuestbookStyle style = buf.readEnum(GuestbookStyle.class);
        GuestbookWood wood = buf.readEnum(GuestbookWood.class);
        CompoundTag tag = buf.readNbt();
        boolean owner = buf.readBoolean();
        boolean deleteOwn = buf.readBoolean();
        int maxMsg = buf.readVarInt();
        int maxWelcome = buf.readVarInt();
        int cooldown = buf.readVarInt();
        return new S2COpenGuestbookPacket(
                pos,
                style,
                wood,
                tag == null ? new CompoundTag() : tag,
                owner,
                deleteOwn,
                maxMsg,
                maxWelcome,
                cooldown);
    }

    public static void handle(S2COpenGuestbookPacket msg, Supplier<NetworkEvent.Context> ctx) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientSetup.handleOpenPacket(msg));
        ctx.get().setPacketHandled(true);
    }
}
