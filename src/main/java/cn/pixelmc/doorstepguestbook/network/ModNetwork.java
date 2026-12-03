package cn.pixelmc.doorstepguestbook.network;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public final class ModNetwork {
    private static final String PROTOCOL_VERSION = "1";
    private static final SimpleChannel CHANNEL =
            NetworkRegistry.newSimpleChannel(
                    ResourceLocation.fromNamespaceAndPath(DoorstepGuestbookMod.MOD_ID, "main"),
                    () -> PROTOCOL_VERSION,
                    PROTOCOL_VERSION::equals,
                    PROTOCOL_VERSION::equals);

    private static boolean registered;

    private ModNetwork() {}

    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        int id = 0;

        CHANNEL.messageBuilder(S2COpenGuestbookPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2COpenGuestbookPacket::encode)
                .decoder(S2COpenGuestbookPacket::decode)
                .consumerMainThread(S2COpenGuestbookPacket::handle)
                .add();

        CHANNEL.messageBuilder(
                        S2CGuestbookFeedbackPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CGuestbookFeedbackPacket::encode)
                .decoder(S2CGuestbookFeedbackPacket::decode)
                .consumerMainThread(S2CGuestbookFeedbackPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SAddEntryPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SAddEntryPacket::encode)
                .decoder(C2SAddEntryPacket::decode)
                .consumerMainThread(C2SAddEntryPacket::handle)
                .add();

        CHANNEL.messageBuilder(
                        C2SUpdateOwnerSettingsPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SUpdateOwnerSettingsPacket::encode)
                .decoder(C2SUpdateOwnerSettingsPacket::decode)
                .consumerMainThread(C2SUpdateOwnerSettingsPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SManageEntryPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SManageEntryPacket::encode)
                .decoder(C2SManageEntryPacket::decode)
                .consumerMainThread(C2SManageEntryPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SCloseGuestbookPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SCloseGuestbookPacket::encode)
                .decoder(C2SCloseGuestbookPacket::decode)
                .consumerMainThread(C2SCloseGuestbookPacket::handle)
                .add();
    }

    public static void sendToServer(Object message) {
        CHANNEL.sendToServer(message);
    }

    public static void sendToPlayer(ServerPlayer player, Object message) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), message);
    }
}
