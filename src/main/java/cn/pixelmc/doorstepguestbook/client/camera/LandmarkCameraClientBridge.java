package cn.pixelmc.doorstepguestbook.client.camera;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.client.GuestbookScreen;
import cn.pixelmc.doorstepguestbook.client.landmark.LandmarkClientPhotos;
import cn.pixelmc.doorstepguestbook.client.landmark.LandmarkOwnerSession;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkNetwork;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoCodec;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSpec;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Arrays;
import java.util.UUID;

/**
 * Client-side landmark capability negotiation and sequential chunked photo uploader.
 *
 * <p>Strictly verifies {@link LandmarkNetwork#isServerChannelPresent()} before sending a hello
 * handshake so legacy servers never receive unknown packets, and keeps new entries hidden whenever
 * capabilities are not negotiated or disabled.
 */
@Mod.EventBusSubscriber(modid = DoorstepGuestbookMod.MOD_ID, value = Dist.CLIENT)
public final class LandmarkCameraClientBridge {
    public record Capabilities(
            boolean negotiated,
            boolean enabled,
            int maxPhotoBytes,
            int chunkSize,
            int targetWidth,
            int targetHeight) {
        public static final Capabilities UNAVAILABLE =
                new Capabilities(
                        false,
                        false,
                        LandmarkPhotoSpec.MAX_PHOTO_BYTES,
                        LandmarkPhotoSpec.CHUNK_SIZE,
                        LandmarkPhotoSpec.TARGET_WIDTH,
                        LandmarkPhotoSpec.TARGET_HEIGHT);
    }

    public record ActiveTicket(
            UUID ticketId,
            UUID deskId,
            String dimension,
            BlockPos pos,
            String deskTitle,
            long expiresAtMs,
            String existingPhotoSha256) {}

    public interface UploadListener {
        void onUploadProgress(int sentChunks, int totalChunks);

        void onUploadCommitted(String sha256);

        void onUploadFailed(String errorCode, String humanMessage);
    }

    private static Capabilities capabilities = Capabilities.UNAVAILABLE;
    private static final CameraBridgeState STATE = new CameraBridgeState();

    /** No reply must leave the player trapped behind a disabled confirmation screen. */
    @SubscribeEvent
    public static void tick(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) {
            return;
        }
        long now = System.nanoTime();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.screen != null) {
            if (STATE.interruptWaitingForScreen(now)) CameraNotice.endWait();
        }
        expire(now);
        CameraNotice.tick(now);
    }

    /** Opening another screen while awaiting a ticket immediately unlocks the wait queue. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (!event.isCanceled() && event.getNewScreen() != null) {
            if (STATE.interruptWaitingForScreen(System.nanoTime())) CameraNotice.endWait();
        }
    }

    static void expire(long now) {
        CameraBridgeState.ExpireOutcome outcome = STATE.expire(now);
        Minecraft mc = Minecraft.getInstance();
        if (outcome.ticketTimedOut() && mc != null && mc.player != null) {
            CameraNotice.error(CameraReceipt.failure("TIMEOUT", false));
        }
        CameraBridgeState.UploadSlot upload = outcome.timedOutUpload();
        if (upload != null) {
            if (upload.listener != null) {
                upload.listener.onUploadFailed("TIMEOUT", humanError("TIMEOUT"));
            } else if (upload.detached && mc != null && mc.player != null) {
                CameraNotice.error(CameraReceipt.uploadFailure("TIMEOUT", upload.commitSent));
            }
        }
    }

    private static void failUpload(CameraBridgeState.UploadSlot upload, String code) {
        if (STATE.activeUpload() != upload) {
            return;
        }
        STATE.clearUpload(upload);
        if (upload.listener != null) {
            upload.listener.onUploadFailed(code, humanError(code));
        } else if (upload.detached) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.player != null) {
                CameraNotice.error(CameraReceipt.uploadFailure(code, upload.commitSent));
            }
        }
    }

    private static UUID currentDesk(BlockPos pos) {
        return LandmarkOwnerSession.stateFor(pos)
                .filter(LandmarkOwnerSession.DeskLandmarkState::landmarkAvailable)
                .map(LandmarkOwnerSession.DeskLandmarkState::deskId)
                .orElse(null);
    }

    private LandmarkCameraClientBridge() {}

    public static Capabilities capabilities() {
        return capabilities;
    }

    public static boolean isRemoteCameraAvailable() {
        return capabilities.negotiated() && capabilities.enabled();
    }

    public static boolean isChannelNegotiated() {
        return capabilities.negotiated() && LandmarkNetwork.isServerChannelPresent();
    }

    public static void requestDeskLandmarkState(BlockPos deskPos) {
        if (deskPos != null && isChannelNegotiated()) {
            LandmarkNetwork.sendToServer(new LandmarkNetwork.C2SQueryDeskLandmarkPacket(deskPos));
        }
    }

    public static void saveDeskLandmark(
            BlockPos deskPos,
            String title,
            String message,
            String sign,
            String stamp,
            boolean includePhoto) {
        UUID expected = currentDesk(deskPos);
        if (expected != null && isChannelNegotiated()) {
            LandmarkNetwork.sendToServer(
                    new LandmarkNetwork.C2SSaveLandmarkPacket(
                            deskPos, title, message, sign, stamp, includePhoto, expected));
        }
    }

    public static void withdrawDeskLandmark(BlockPos deskPos) {
        UUID expected = currentDesk(deskPos);
        if (expected != null && isChannelNegotiated()) {
            LandmarkNetwork.sendToServer(
                    new LandmarkNetwork.C2SWithdrawLandmarkPacket(deskPos, expected));
        }
    }

    public static void onLandmarkDeskState(LandmarkNetwork.S2CLandmarkDeskStatePacket pkt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null
                && mc.screen instanceof GuestbookScreen screen
                && pkt.pos() != null
                && pkt.pos().equals(screen.getBlockPos())
                && screen.acceptsLandmark(pkt.deskId())) {
            LandmarkOwnerSession.onServerState(pkt);
            screen.onLandmarkStateUpdated(pkt);
        }
    }

    @SubscribeEvent
    public static void onClientLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        reset();
        // Verify remote support BEFORE sending hello so legacy servers never see unknown packets.
        if (LandmarkNetwork.isServerChannelPresent()) {
            LandmarkNetwork.sendToServer(
                    new LandmarkNetwork.C2SHelloPacket(
                            LandmarkPhotoSpec.PROTOCOL_VERSION, true, true));
        }
    }

    @SubscribeEvent
    public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
        LandmarkCameraController.abortAll();
    }

    public static void reset() {
        capabilities = Capabilities.UNAVAILABLE;
        STATE.reset();
        CameraNotice.clear();
        LandmarkClientPhotos.clearPending();
        LandmarkOwnerSession.clearAll();
    }

    public static long connectionEpoch() {
        return STATE.connectionEpoch();
    }

    public static boolean isTerminalTicketError(String errorCode) {
        return CameraBridgeState.isTerminalTicketError(errorCode);
    }

    public static boolean hasPendingCommit(UUID ticketId) {
        return STATE.hasPendingCommit(ticketId);
    }

    public static boolean detachUploadIfPendingCommit(UUID ticketId) {
        return STATE.detachUploadIfPendingCommit(ticketId);
    }

    public static boolean canRequestRemoteCamera(BlockPos deskPos) {
        if (!isRemoteCameraAvailable() || !isChannelNegotiated() || deskPos == null) {
            return false;
        }
        return currentDesk(deskPos) != null && !STATE.hasActiveTicketRequest(System.nanoTime());
    }

    public static void onCapabilities(LandmarkNetwork.S2CCapabilitiesPacket packet) {
        // Prime only the local drawing tools, not a player, world, image or GL texture.
        if (packet.enabled()) CameraRoll.warm();
        capabilities =
                new Capabilities(
                        true,
                        packet.enabled(),
                        Math.max(LandmarkPhotoSpec.MIN_PHOTO_BYTES, packet.maxPhotoBytes()),
                        Math.max(4096, Math.min(LandmarkPhotoSpec.CHUNK_SIZE, packet.chunkSize())),
                        packet.targetWidth(),
                        packet.targetHeight());
    }

    /**
     * Requests a server-signed one-time photo ticket while standing at the origin guestbook desk.
     */
    public static boolean requestRemoteCamera(BlockPos deskPos) {
        if (!isRemoteCameraAvailable() || !isChannelNegotiated() || deskPos == null) {
            return false;
        }
        UUID deskId = currentDesk(deskPos);
        if (deskId == null || !STATE.beginTicketRequest(deskId, System.nanoTime())) {
            return false;
        }
        CameraNotice.waiting();
        LandmarkNetwork.sendToServer(new LandmarkNetwork.C2SRequestTicketPacket(deskPos));
        return true;
    }

    public static void onTicket(LandmarkNetwork.S2CTicketPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return;
        }
        CameraBridgeState.TicketResolution resolution =
                STATE.onTicketResponse(
                        packet.ok(),
                        packet.ticketId(),
                        packet.deskId(),
                        packet.errorCode(),
                        mc.screen != null,
                        System.nanoTime());
        switch (resolution.action()) {
            case IGNORE -> {
                return;
            }
            case CANCEL_STALE_TICKET -> {
                if (resolution.cancelTicketId() != null) {
                    cancelTicket(resolution.cancelTicketId());
                }
                return;
            }
            case SHOW_ERROR -> {
                CameraNotice.error(CameraReceipt.failure(resolution.errorCode(), false));
                return;
            }
            case ENTER_CAMERA -> {
                ActiveTicket ticket =
                        new ActiveTicket(
                                packet.ticketId(),
                                packet.deskId(),
                                packet.dimension(),
                                packet.pos(),
                                packet.deskTitle(),
                                packet.expiresAtMs(),
                                packet.existingPhotoSha256());
                CameraNotice.endWait();
                if (!LandmarkCameraController.enter(ticket)) {
                    cancelTicket(packet.ticketId());
                    CameraNotice.error(CameraReceipt.failure(null, false));
                }
            }
        }
    }

    public static void startUpload(
            ActiveTicket ticket, LandmarkPhotoCodec.EncodeResult encoded, UploadListener listener) {
        startUpload(ticket, encoded, STATE.connectionEpoch(), listener);
    }

    public static void startUpload(
            ActiveTicket ticket,
            LandmarkPhotoCodec.EncodeResult encoded,
            long expectedConnectionEpoch,
            UploadListener listener) {
        if (ticket == null || encoded == null || !encoded.ok()) {
            if (listener != null) {
                listener.onUploadFailed("ENCODE_FAILED", humanError("ENCODE_FAILED"));
            }
            return;
        }
        if (expectedConnectionEpoch != STATE.connectionEpoch()) {
            if (listener != null) {
                listener.onUploadFailed("DISCONNECTED", humanError("DISCONNECTED"));
            }
            return;
        }
        if (!isRemoteCameraAvailable()) {
            if (listener != null) {
                listener.onUploadFailed("FEATURE_DISABLED", humanError("FEATURE_DISABLED"));
            }
            return;
        }
        int chunkSize = capabilities.chunkSize();
        CameraBridgeState.UploadSlot upload =
                STATE.startUpload(
                        ticket.ticketId(),
                        ticket.deskId(),
                        encoded.sha256(),
                        encoded.mime(),
                        encoded.bytes(),
                        chunkSize,
                        expectedConnectionEpoch,
                        System.nanoTime(),
                        listener);
        if (upload == null) {
            if (listener != null) {
                listener.onUploadFailed("DISCONNECTED", humanError("DISCONNECTED"));
            }
            return;
        }
        LandmarkNetwork.sendToServer(
                new LandmarkNetwork.C2SUploadBeginPacket(
                        upload.ticketId,
                        upload.sha256,
                        upload.mime,
                        upload.bytes.length,
                        upload.chunkCount,
                        encoded.width(),
                        encoded.height()));
    }

    public static CameraBridgeState.CancelDecision cancelOrDetachUpload(UUID ticketId) {
        CameraBridgeState.CancelDecision decision = STATE.cancelOrDetachUpload(ticketId);
        if (decision == CameraBridgeState.CancelDecision.CANCEL_BEFORE_COMMIT
                && ticketId != null
                && isRemoteCameraAvailable()) {
            LandmarkNetwork.sendToServer(new LandmarkNetwork.C2SUploadCancelPacket(ticketId));
        }
        return decision;
    }

    public static void cancelTicket(UUID ticketId) {
        STATE.clearUploadForTicket(ticketId);
        if (ticketId != null && isRemoteCameraAvailable()) {
            LandmarkNetwork.sendToServer(new LandmarkNetwork.C2SUploadCancelPacket(ticketId));
        }
    }

    public static void onUploadAck(LandmarkNetwork.S2CUploadAckPacket ack) {
        CameraBridgeState.UploadSlot upload = STATE.activeUploadFor(ack.ticketId());
        if (upload == null || upload.connectionEpoch != STATE.connectionEpoch()) {
            return;
        }
        upload.progressAtNs = System.nanoTime();
        switch (ack.status()) {
            case READY, CHUNK_ACK -> {
                int next = ack.nextChunkIndex();
                if (next < 0 || next > upload.chunkCount) {
                    failUpload(upload, "CHUNK_INDEX");
                    return;
                }
                if (upload.listener != null) {
                    upload.listener.onUploadProgress(next, upload.chunkCount);
                }
                if (next >= upload.chunkCount) {
                    STATE.markCommitSent(upload);
                    LandmarkNetwork.sendToServer(
                            new LandmarkNetwork.C2SUploadCommitPacket(
                                    upload.ticketId, upload.sha256));
                } else {
                    sendChunk(upload, next);
                }
            }
            case ALREADY_PRESENT -> {
                if (upload.listener != null) {
                    upload.listener.onUploadProgress(upload.chunkCount, upload.chunkCount);
                }
                STATE.markCommitSent(upload);
                LandmarkNetwork.sendToServer(
                        new LandmarkNetwork.C2SUploadCommitPacket(upload.ticketId, upload.sha256));
            }
            case COMMITTED -> {
                if (!upload.sha256.equals(ack.sha256())) {
                    failUpload(upload, "SHA256_MISMATCH");
                    return;
                }
                STATE.clearUpload(upload);
                LandmarkOwnerSession.onPhotoCommitted(upload.deskId, ack.sha256(), upload.bytes);
                if (upload.listener != null) {
                    upload.listener.onUploadCommitted(ack.sha256());
                } else if (upload.detached) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.player != null) {
                        CameraNotice.saved(commitFeedbackMessage(upload.deskId));
                    }
                }
            }
            case REJECTED -> {
                failUpload(upload, ack.errorCode());
            }
        }
    }

    public static String commitFeedbackMessage(UUID deskId) {
        return CameraReceipt.saved(
                LandmarkOwnerSession.isRegistered(deskId),
                LandmarkOwnerSession.isRegisteredTextOnly(deskId));
    }

    private static void sendChunk(CameraBridgeState.UploadSlot upload, int index) {
        int start = index * upload.chunkSize;
        int end = Math.min(upload.bytes.length, start + upload.chunkSize);
        byte[] slice = Arrays.copyOfRange(upload.bytes, start, end);
        LandmarkNetwork.sendToServer(
                new LandmarkNetwork.C2SUploadChunkPacket(upload.ticketId, index, slice));
    }

    public static String humanError(String errorCode) {
        return CameraReceipt.failure(errorCode, true);
    }
}
