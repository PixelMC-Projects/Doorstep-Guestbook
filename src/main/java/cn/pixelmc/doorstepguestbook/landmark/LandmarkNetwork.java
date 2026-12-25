package cn.pixelmc.doorstepguestbook.landmark;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraClientBridge;
import cn.pixelmc.doorstepguestbook.client.landmark.LandmarkClientPhotos;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSessionService.UploadAckStatus;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Optional backward-compatible landmark channel ({@code doorstepguestbook:landmark}, protocol 1).
 *
 * <p>Accepts {@link NetworkRegistry#ABSENT} on both sides so legacy release clients can always join
 * updated servers and updated clients can always join legacy servers. Neither side sends packets on
 * this channel unless remote presence and explicit capability negotiation have succeeded.
 */
public final class LandmarkNetwork {
    public static final String PROTOCOL_VERSION = "1";
    public static final ResourceLocation CHANNEL_NAME =
            ResourceLocation.fromNamespaceAndPath(DoorstepGuestbookMod.MOD_ID, "landmark");

    private static final SimpleChannel CHANNEL =
            NetworkRegistry.newSimpleChannel(
                    CHANNEL_NAME,
                    () -> PROTOCOL_VERSION,
                    v -> NetworkRegistry.ABSENT.equals(v) || PROTOCOL_VERSION.equals(v),
                    v -> NetworkRegistry.ABSENT.equals(v) || PROTOCOL_VERSION.equals(v));

    private static boolean registered;

    private LandmarkNetwork() {}

    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        int id = 0;

        CHANNEL.messageBuilder(C2SHelloPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SHelloPacket::encode)
                .decoder(C2SHelloPacket::decode)
                .consumerMainThread(C2SHelloPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CCapabilitiesPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CCapabilitiesPacket::encode)
                .decoder(S2CCapabilitiesPacket::decode)
                .consumerMainThread(S2CCapabilitiesPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SRequestTicketPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SRequestTicketPacket::encode)
                .decoder(C2SRequestTicketPacket::decode)
                .consumerMainThread(C2SRequestTicketPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CTicketPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CTicketPacket::encode)
                .decoder(S2CTicketPacket::decode)
                .consumerMainThread(S2CTicketPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SUploadBeginPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SUploadBeginPacket::encode)
                .decoder(C2SUploadBeginPacket::decode)
                .consumerMainThread(C2SUploadBeginPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SUploadChunkPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SUploadChunkPacket::encode)
                .decoder(C2SUploadChunkPacket::decode)
                .consumerMainThread(C2SUploadChunkPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SUploadCommitPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SUploadCommitPacket::encode)
                .decoder(C2SUploadCommitPacket::decode)
                .consumerMainThread(C2SUploadCommitPacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SUploadCancelPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SUploadCancelPacket::encode)
                .decoder(C2SUploadCancelPacket::decode)
                .consumerMainThread(C2SUploadCancelPacket::handle)
                .add();

        CHANNEL.messageBuilder(S2CUploadAckPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CUploadAckPacket::encode)
                .decoder(S2CUploadAckPacket::decode)
                .consumerMainThread(S2CUploadAckPacket::handle)
                .add();

        // N6b: owner landmark bookmark & authorization-gated on-demand photo download (IDs 9..15)
        CHANNEL.messageBuilder(
                        C2SQueryDeskLandmarkPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SQueryDeskLandmarkPacket::encode)
                .decoder(C2SQueryDeskLandmarkPacket::decode)
                .consumerMainThread(C2SQueryDeskLandmarkPacket::handle)
                .add();

        CHANNEL.messageBuilder(
                        S2CLandmarkDeskStatePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CLandmarkDeskStatePacket::encode)
                .decoder(S2CLandmarkDeskStatePacket::decode)
                .consumerMainThread(S2CLandmarkDeskStatePacket::handle)
                .add();

        CHANNEL.messageBuilder(C2SSaveLandmarkPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SSaveLandmarkPacket::encode)
                .decoder(C2SSaveLandmarkPacket::decode)
                .consumerMainThread(C2SSaveLandmarkPacket::handle)
                .add();

        CHANNEL.messageBuilder(
                        C2SWithdrawLandmarkPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SWithdrawLandmarkPacket::encode)
                .decoder(C2SWithdrawLandmarkPacket::decode)
                .consumerMainThread(C2SWithdrawLandmarkPacket::handle)
                .add();

        CHANNEL.messageBuilder(
                        C2SPhotoDownloadRequestPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SPhotoDownloadRequestPacket::encode)
                .decoder(C2SPhotoDownloadRequestPacket::decode)
                .consumerMainThread(C2SPhotoDownloadRequestPacket::handle)
                .add();

        CHANNEL.messageBuilder(
                        S2CPhotoDownloadMetaPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CPhotoDownloadMetaPacket::encode)
                .decoder(S2CPhotoDownloadMetaPacket::decode)
                .consumerMainThread(S2CPhotoDownloadMetaPacket::handle)
                .add();

        CHANNEL.messageBuilder(
                        S2CPhotoDownloadChunkPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CPhotoDownloadChunkPacket::encode)
                .decoder(S2CPhotoDownloadChunkPacket::decode)
                .consumerMainThread(S2CPhotoDownloadChunkPacket::handle)
                .add();
    }

    /** Checks whether the currently connected server advertises the optional landmark channel. */
    public static boolean isServerChannelPresent() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return false;
        }
        ClientPacketListener conn = mc.getConnection();
        return conn != null && CHANNEL.isRemotePresent(conn.getConnection());
    }

    /** Checks whether the given player's client advertises the optional landmark channel. */
    public static boolean isPlayerChannelPresent(ServerPlayer player) {
        return player != null
                && player.connection != null
                && CHANNEL.isRemotePresent(player.connection.connection);
    }

    public static void sendToServer(Object message) {
        if (isServerChannelPresent()) {
            CHANNEL.sendToServer(message);
        }
    }

    public static void sendToPlayer(ServerPlayer player, Object message) {
        if (isPlayerChannelPresent(player)) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), message);
        }
    }

    public record C2SHelloPacket(
            int protocolVersion, boolean supportsRemoteCamera, boolean supportsJpeg) {
        public static void encode(C2SHelloPacket msg, FriendlyByteBuf buf) {
            buf.writeVarInt(msg.protocolVersion);
            buf.writeBoolean(msg.supportsRemoteCamera);
            buf.writeBoolean(msg.supportsJpeg);
        }

        public static C2SHelloPacket decode(FriendlyByteBuf buf) {
            return new C2SHelloPacket(buf.readVarInt(), buf.readBoolean(), buf.readBoolean());
        }

        public static void handle(C2SHelloPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                LandmarkServerRuntime.handleHello(player, msg);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record S2CCapabilitiesPacket(
            boolean enabled, int maxPhotoBytes, int chunkSize, int targetWidth, int targetHeight) {
        public static void encode(S2CCapabilitiesPacket msg, FriendlyByteBuf buf) {
            buf.writeBoolean(msg.enabled);
            buf.writeVarInt(msg.maxPhotoBytes);
            buf.writeVarInt(msg.chunkSize);
            buf.writeVarInt(msg.targetWidth);
            buf.writeVarInt(msg.targetHeight);
        }

        public static S2CCapabilitiesPacket decode(FriendlyByteBuf buf) {
            return new S2CCapabilitiesPacket(
                    buf.readBoolean(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt());
        }

        public static void handle(S2CCapabilitiesPacket msg, Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(
                    Dist.CLIENT, () -> () -> LandmarkCameraClientBridge.onCapabilities(msg));
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SRequestTicketPacket(BlockPos pos) {
        public static void encode(C2SRequestTicketPacket msg, FriendlyByteBuf buf) {
            buf.writeBlockPos(msg.pos);
        }

        public static C2SRequestTicketPacket decode(FriendlyByteBuf buf) {
            return new C2SRequestTicketPacket(buf.readBlockPos());
        }

        public static void handle(C2SRequestTicketPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                LandmarkServerRuntime.handleRequestTicket(player, msg.pos);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record S2CTicketPacket(
            boolean ok,
            UUID ticketId,
            UUID deskId,
            String dimension,
            BlockPos pos,
            String deskTitle,
            long expiresAtMs,
            String existingPhotoSha256,
            String errorCode) {
        private static final UUID ZERO = new UUID(0L, 0L);

        public static void encode(S2CTicketPacket msg, FriendlyByteBuf buf) {
            buf.writeBoolean(msg.ok);
            buf.writeUUID(msg.ticketId == null ? ZERO : msg.ticketId);
            buf.writeUUID(msg.deskId == null ? ZERO : msg.deskId);
            buf.writeUtf(msg.dimension == null ? "" : msg.dimension, 128);
            buf.writeBlockPos(msg.pos == null ? BlockPos.ZERO : msg.pos);
            buf.writeUtf(msg.deskTitle == null ? "" : msg.deskTitle, 64);
            buf.writeVarLong(msg.expiresAtMs);
            buf.writeUtf(msg.existingPhotoSha256 == null ? "" : msg.existingPhotoSha256, 64);
            buf.writeUtf(msg.errorCode == null ? "" : msg.errorCode, 48);
        }

        public static S2CTicketPacket decode(FriendlyByteBuf buf) {
            return new S2CTicketPacket(
                    buf.readBoolean(),
                    buf.readUUID(),
                    buf.readUUID(),
                    buf.readUtf(128),
                    buf.readBlockPos(),
                    buf.readUtf(64),
                    buf.readVarLong(),
                    buf.readUtf(64),
                    buf.readUtf(48));
        }

        public static void handle(S2CTicketPacket msg, Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(
                    Dist.CLIENT, () -> () -> LandmarkCameraClientBridge.onTicket(msg));
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SUploadBeginPacket(
            UUID ticketId,
            String sha256,
            String mime,
            int totalBytes,
            int chunkCount,
            int width,
            int height) {
        public static void encode(C2SUploadBeginPacket msg, FriendlyByteBuf buf) {
            buf.writeUUID(msg.ticketId);
            buf.writeUtf(msg.sha256, 64);
            buf.writeUtf(msg.mime, 32);
            buf.writeVarInt(msg.totalBytes);
            buf.writeVarInt(msg.chunkCount);
            buf.writeVarInt(msg.width);
            buf.writeVarInt(msg.height);
        }

        public static C2SUploadBeginPacket decode(FriendlyByteBuf buf) {
            return new C2SUploadBeginPacket(
                    buf.readUUID(),
                    buf.readUtf(64),
                    buf.readUtf(32),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt());
        }

        public static void handle(C2SUploadBeginPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                LandmarkServerRuntime.handleUploadBegin(player, msg);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SUploadChunkPacket(UUID ticketId, int chunkIndex, byte[] payload) {
        public static void encode(C2SUploadChunkPacket msg, FriendlyByteBuf buf) {
            buf.writeUUID(msg.ticketId);
            buf.writeVarInt(msg.chunkIndex);
            buf.writeByteArray(msg.payload);
        }

        public static C2SUploadChunkPacket decode(FriendlyByteBuf buf) {
            return new C2SUploadChunkPacket(
                    buf.readUUID(),
                    buf.readVarInt(),
                    buf.readByteArray(LandmarkPhotoSpec.CHUNK_SIZE));
        }

        public static void handle(C2SUploadChunkPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                LandmarkServerRuntime.handleUploadChunk(player, msg);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SUploadCommitPacket(UUID ticketId, String sha256) {
        public static void encode(C2SUploadCommitPacket msg, FriendlyByteBuf buf) {
            buf.writeUUID(msg.ticketId);
            buf.writeUtf(msg.sha256, 64);
        }

        public static C2SUploadCommitPacket decode(FriendlyByteBuf buf) {
            return new C2SUploadCommitPacket(buf.readUUID(), buf.readUtf(64));
        }

        public static void handle(C2SUploadCommitPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                LandmarkServerRuntime.handleUploadCommit(player, msg);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SUploadCancelPacket(UUID ticketId) {
        public static void encode(C2SUploadCancelPacket msg, FriendlyByteBuf buf) {
            buf.writeUUID(msg.ticketId);
        }

        public static C2SUploadCancelPacket decode(FriendlyByteBuf buf) {
            return new C2SUploadCancelPacket(buf.readUUID());
        }

        public static void handle(C2SUploadCancelPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                LandmarkServerRuntime.handleUploadCancel(player, msg.ticketId);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record S2CUploadAckPacket(
            UUID ticketId,
            UploadAckStatus status,
            int nextChunkIndex,
            String sha256,
            String errorCode) {
        public static void encode(S2CUploadAckPacket msg, FriendlyByteBuf buf) {
            buf.writeUUID(msg.ticketId);
            buf.writeEnum(msg.status);
            buf.writeVarInt(msg.nextChunkIndex);
            buf.writeUtf(msg.sha256 == null ? "" : msg.sha256, 64);
            buf.writeUtf(msg.errorCode == null ? "" : msg.errorCode, 48);
        }

        public static S2CUploadAckPacket decode(FriendlyByteBuf buf) {
            return new S2CUploadAckPacket(
                    buf.readUUID(),
                    buf.readEnum(UploadAckStatus.class),
                    buf.readVarInt(),
                    buf.readUtf(64),
                    buf.readUtf(48));
        }

        public static void handle(S2CUploadAckPacket msg, Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(
                    Dist.CLIENT, () -> () -> LandmarkCameraClientBridge.onUploadAck(msg));
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SQueryDeskLandmarkPacket(BlockPos pos) {
        public static void encode(C2SQueryDeskLandmarkPacket msg, FriendlyByteBuf buf) {
            buf.writeBlockPos(msg.pos);
        }

        public static C2SQueryDeskLandmarkPacket decode(FriendlyByteBuf buf) {
            return new C2SQueryDeskLandmarkPacket(buf.readBlockPos());
        }

        public static void handle(
                C2SQueryDeskLandmarkPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                LandmarkServerRuntime.handleQueryDeskLandmark(player, msg.pos);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record S2CLandmarkDeskStatePacket(
            BlockPos pos,
            boolean landmarkAvailable,
            UUID deskId,
            boolean registered,
            String landmarkId,
            String title,
            String message,
            String sign,
            String stamp,
            String photoSha256,
            int usedCount,
            int maxLimit,
            boolean readOnly,
            String feedbackMessage,
            boolean feedbackError,
            boolean photoPublished) {
        private static final UUID ZERO = new UUID(0L, 0L);

        public static void encode(S2CLandmarkDeskStatePacket msg, FriendlyByteBuf buf) {
            buf.writeBlockPos(msg.pos == null ? BlockPos.ZERO : msg.pos);
            buf.writeBoolean(msg.landmarkAvailable);
            buf.writeUUID(msg.deskId == null ? ZERO : msg.deskId);
            buf.writeBoolean(msg.registered);
            buf.writeUtf(msg.landmarkId == null ? "" : msg.landmarkId, 48);
            buf.writeUtf(msg.title == null ? "" : msg.title, 64);
            buf.writeUtf(msg.message == null ? "" : msg.message, 160);
            buf.writeUtf(msg.sign == null ? "" : msg.sign, 64);
            buf.writeUtf(msg.stamp == null ? "snow" : msg.stamp, 16);
            buf.writeUtf(msg.photoSha256 == null ? "" : msg.photoSha256, 64);
            buf.writeVarInt(msg.usedCount);
            buf.writeVarInt(msg.maxLimit);
            buf.writeBoolean(msg.readOnly);
            buf.writeUtf(msg.feedbackMessage == null ? "" : msg.feedbackMessage, 128);
            buf.writeBoolean(msg.feedbackError);
            buf.writeBoolean(msg.photoPublished);
        }

        public static S2CLandmarkDeskStatePacket decode(FriendlyByteBuf buf) {
            BlockPos pos = buf.readBlockPos();
            boolean avail = buf.readBoolean();
            UUID rawDesk = buf.readUUID();
            UUID deskId = ZERO.equals(rawDesk) ? null : rawDesk;
            return new S2CLandmarkDeskStatePacket(
                    pos,
                    avail,
                    deskId,
                    buf.readBoolean(),
                    buf.readUtf(48),
                    buf.readUtf(64),
                    buf.readUtf(160),
                    buf.readUtf(64),
                    buf.readUtf(16),
                    buf.readUtf(64),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readBoolean(),
                    buf.readUtf(128),
                    buf.readBoolean(),
                    buf.isReadable() && buf.readBoolean());
        }

        public static void handle(
                S2CLandmarkDeskStatePacket msg, Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(
                    Dist.CLIENT, () -> () -> LandmarkCameraClientBridge.onLandmarkDeskState(msg));
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SSaveLandmarkPacket(
            BlockPos pos,
            String title,
            String message,
            String sign,
            String stamp,
            boolean includePhoto,
            UUID expectedDesk) {
        public static void encode(C2SSaveLandmarkPacket msg, FriendlyByteBuf buf) {
            buf.writeBlockPos(msg.pos);
            buf.writeUtf(msg.title == null ? "" : msg.title, 64);
            buf.writeUtf(msg.message == null ? "" : msg.message, 160);
            buf.writeUtf(msg.sign == null ? "" : msg.sign, 64);
            buf.writeUtf(msg.stamp == null ? "snow" : msg.stamp, 16);
            buf.writeBoolean(msg.includePhoto);
            buf.writeUUID(msg.expectedDesk);
        }

        public static C2SSaveLandmarkPacket decode(FriendlyByteBuf buf) {
            return new C2SSaveLandmarkPacket(
                    buf.readBlockPos(),
                    buf.readUtf(64),
                    buf.readUtf(160),
                    buf.readUtf(64),
                    buf.readUtf(16),
                    buf.readBoolean(),
                    buf.readUUID());
        }

        public static void handle(C2SSaveLandmarkPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                LandmarkServerRuntime.handleSaveLandmark(player, msg);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SWithdrawLandmarkPacket(BlockPos pos, UUID expectedDesk) {
        public static void encode(C2SWithdrawLandmarkPacket msg, FriendlyByteBuf buf) {
            buf.writeBlockPos(msg.pos);
            buf.writeUUID(msg.expectedDesk);
        }

        public static C2SWithdrawLandmarkPacket decode(FriendlyByteBuf buf) {
            return new C2SWithdrawLandmarkPacket(buf.readBlockPos(), buf.readUUID());
        }

        public static void handle(
                C2SWithdrawLandmarkPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                LandmarkServerRuntime.handleWithdrawLandmark(player, msg.pos, msg.expectedDesk);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record C2SPhotoDownloadRequestPacket(
            UUID requestId, byte mode, String archiveId, String targetId, String expectedSha256) {
        public static void encode(C2SPhotoDownloadRequestPacket msg, FriendlyByteBuf buf) {
            buf.writeUUID(msg.requestId);
            buf.writeByte(msg.mode);
            buf.writeUtf(msg.archiveId == null ? "" : msg.archiveId, 48);
            buf.writeUtf(msg.targetId == null ? "" : msg.targetId, 64);
            buf.writeUtf(msg.expectedSha256 == null ? "" : msg.expectedSha256, 64);
        }

        public static C2SPhotoDownloadRequestPacket decode(FriendlyByteBuf buf) {
            return new C2SPhotoDownloadRequestPacket(
                    buf.readUUID(),
                    buf.readByte(),
                    buf.readUtf(48),
                    buf.readUtf(64),
                    buf.readUtf(64));
        }

        public static void handle(
                C2SPhotoDownloadRequestPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) {
                LandmarkServerRuntime.handlePhotoDownloadRequest(player, msg);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record S2CPhotoDownloadMetaPacket(
            UUID requestId,
            boolean ok,
            int totalBytes,
            int chunkCount,
            String sha256,
            String mime,
            String errorCode) {
        public static void encode(S2CPhotoDownloadMetaPacket msg, FriendlyByteBuf buf) {
            buf.writeUUID(msg.requestId);
            buf.writeBoolean(msg.ok);
            buf.writeVarInt(msg.totalBytes);
            buf.writeVarInt(msg.chunkCount);
            buf.writeUtf(msg.sha256 == null ? "" : msg.sha256, 64);
            buf.writeUtf(msg.mime == null ? "" : msg.mime, 32);
            buf.writeUtf(msg.errorCode == null ? "" : msg.errorCode, 48);
        }

        public static S2CPhotoDownloadMetaPacket decode(FriendlyByteBuf buf) {
            return new S2CPhotoDownloadMetaPacket(
                    buf.readUUID(),
                    buf.readBoolean(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readUtf(64),
                    buf.readUtf(32),
                    buf.readUtf(48));
        }

        public static void handle(
                S2CPhotoDownloadMetaPacket msg, Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(
                    Dist.CLIENT, () -> () -> LandmarkClientPhotos.onDownloadMeta(msg));
            ctx.get().setPacketHandled(true);
        }
    }

    public record S2CPhotoDownloadChunkPacket(UUID requestId, int chunkIndex, byte[] payload) {
        public static void encode(S2CPhotoDownloadChunkPacket msg, FriendlyByteBuf buf) {
            buf.writeUUID(msg.requestId);
            buf.writeVarInt(msg.chunkIndex);
            buf.writeByteArray(msg.payload);
        }

        public static S2CPhotoDownloadChunkPacket decode(FriendlyByteBuf buf) {
            return new S2CPhotoDownloadChunkPacket(
                    buf.readUUID(),
                    buf.readVarInt(),
                    buf.readByteArray(LandmarkPhotoSpec.CHUNK_SIZE));
        }

        public static void handle(
                S2CPhotoDownloadChunkPacket msg, Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(
                    Dist.CLIENT, () -> () -> LandmarkClientPhotos.onDownloadChunk(msg));
            ctx.get().setPacketHandled(true);
        }
    }
}
