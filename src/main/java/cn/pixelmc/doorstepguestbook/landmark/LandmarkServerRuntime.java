package cn.pixelmc.doorstepguestbook.landmark;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.blockentity.GuestbookBlockEntity;
import cn.pixelmc.doorstepguestbook.config.GuestbookServerConfig;
import cn.pixelmc.doorstepguestbook.landmark.GuestbookDeskLedger.DeskRecord;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkManagerBridge.CommentSnapshot;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoDownloadService.DownloadPlan;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSessionService.PreparedCommit;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSessionService.TicketIssueResult;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSessionService.UploadAck;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSessionService.UploadAckStatus;
import cn.pixelmc.doorstepguestbook.model.GuestbookEntry;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Server lifecycle wiring for landmark desk ledger, photo authorization/upload sessions, bounded
 * background JPEG decode worker, and clean authorization-gated photo access.
 */
@Mod.EventBusSubscriber(modid = DoorstepGuestbookMod.MOD_ID)
public final class LandmarkServerRuntime implements LandmarkPhotoAccess {
    private static final double OPEN_REACH_SQR = 100.0;

    private static volatile LandmarkServerRuntime active;

    private final MinecraftServer server;
    private final GuestbookDeskLedger ledger;
    private final LandmarkPhotoStore store;
    private final LandmarkPhotoSessionService sessions;
    private final LandmarkPhotoDownloadService downloadService = new LandmarkPhotoDownloadService();
    private final ExecutorService verifyWorker;
    private final LandmarkPublicationQueue publications;
    private final Map<Object, UUID> connectionIds = new WeakHashMap<>();
    private long tickCounter;

    private LandmarkServerRuntime(MinecraftServer server) {
        this.server = server;
        this.ledger = GuestbookDeskLedger.get(server);
        this.ledger.core().setDirtyCallback(this.ledger::setDirty);
        Path storeDir = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("doorstepguestbook_photos");
        this.store = new LandmarkPhotoStore(storeDir, LandmarkPhotoSpec.DEFAULT_STORE_MAX_BYTES);
        this.sessions = new LandmarkPhotoSessionService(this.ledger.core(), this.store);
        this.sessions.setFeatureEnabled(isRemoteCameraEnabled());
        this.verifyWorker =
                Executors.newSingleThreadExecutor(
                        r -> {
                            Thread t = new Thread(r, "doorstep-photo-verify");
                            t.setDaemon(true);
                            return t;
                        });
        this.publications =
                new LandmarkPublicationQueue(
                        store,
                        action ->
                                server.execute(
                                        () -> {
                                            if (active == this) action.run();
                                        }),
                        verifyWorker);
        this.sessions.setPhotoBoundListener(
                (desk, actor) -> {
                    if (desk == null || !LandmarkManagerBridge.isAvailable()) return;
                    UUID ownerUuid = desk.ownerUuid() != null ? desk.ownerUuid() : actor;
                    if (ownerUuid != null && !desk.boundPhotoSha256().isEmpty()) {
                        publications.retake(
                                desk.deskId(),
                                ownerUuid,
                                desk.boundPhotoSha256(),
                                desk.boundPhotoMime(),
                                desk.photoUpdatedAtMs());
                    }
                });
    }

    public static Optional<LandmarkServerRuntime> current() {
        return Optional.ofNullable(active);
    }

    public static Optional<LandmarkPhotoAccess> photoAccess() {
        return Optional.ofNullable(active);
    }

    private static boolean isRemoteCameraEnabled() {
        try {
            return GuestbookServerConfig.ENABLE_REMOTE_LANDMARK_CAMERA.get();
        } catch (IllegalStateException unloaded) {
            return false;
        }
    }

    @SubscribeEvent
    public static void onServerStarting(ServerStartingEvent event) {
        active = new LandmarkServerRuntime(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        LandmarkServerRuntime runtime = active;
        active = null;
        if (runtime != null) {
            runtime.verifyWorker.shutdownNow();
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        LandmarkServerRuntime runtime = active;
        if (runtime != null && event.getEntity() instanceof ServerPlayer sp) {
            runtime.sessions.onPlayerDisconnect(sp.getUUID());
            runtime.downloadService.onPlayerDisconnect(sp.getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        LandmarkServerRuntime runtime = active;
        if (runtime != null && (++runtime.tickCounter % 200L) == 0L) {
            runtime.sessions.setFeatureEnabled(isRemoteCameraEnabled());
            runtime.sessions.pruneExpired(System.currentTimeMillis());
        }
    }

    public GuestbookDeskLedger.LedgerCore ledger() {
        return ledger.core();
    }

    public LandmarkPhotoSessionService sessions() {
        return sessions;
    }

    /** Registers or updates a live block entity in the persistent ledger without reverting photos. */
    public UUID syncLiveDesk(ServerLevel level, BlockPos pos, UUID candidateDeskId, UUID ownerUuid) {
        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();
        var outcome = ledger.core().registerOrUpdate(candidateDeskId, dim, pos.asLong(), ownerUuid, now);
        if (outcome.replacedDeskId() != null) {
            sessions.onDeskInvalidated(outcome.replacedDeskId());
            publications.remove(outcome.replacedDeskId(), "replaced");
        }
        if (outcome.ownerChanged()) {
            sessions.onDeskInvalidated(outcome.record().deskId());
            // A newly placed desk can be observed before the placer is known.
            // Previously owned desks instead get a fresh id and retire through replacedDeskId.
        }
        return outcome.record().deskId();
    }

    /** Immediately invalidates the desk, revokes in-flight tickets, and informs Manager. */
    public void onDeskRemoved(ServerLevel level, BlockPos pos, UUID deskId) {
        String dim = level.dimension().location().toString();
        var removed = ledger.core().markRemoved(deskId, dim, pos.asLong(), System.currentTimeMillis());
        removed.ifPresent(
                r -> {
                    sessions.onDeskInvalidated(r.deskId());
                    publications.remove(r.deskId(), "broken");
                });
        if (deskId != null && removed.isEmpty() && ledger.core().find(deskId).isEmpty()) {
            sessions.onDeskInvalidated(deskId);
            publications.remove(deskId, "broken");
        }
    }

    /** Silently syncs guestbook comments to Manager if this desk is registered as a landmark. */
    public void syncDeskComments(GuestbookBlockEntity guestbook) {
        if (guestbook == null || !LandmarkManagerBridge.isAvailable()) {
            return;
        }
        UUID deskId = guestbook.getData().getDeskId();
        if (deskId == null) {
            return;
        }
        var entries = guestbook.getData().getEntries();
        java.util.List<CommentSnapshot> snapshots = buildCommentSnapshots(entries);
        LandmarkManagerBridge.syncComments(deskId, entries.size(), snapshots);
    }

    private static java.util.List<CommentSnapshot> buildCommentSnapshots(
            java.util.List<GuestbookEntry> entries) {
        java.util.List<CommentSnapshot> out = new java.util.ArrayList<>(Math.min(entries.size(), 200));
        int cap = Math.min(entries.size(), 200);
        for (int i = 0; i < cap; i++) {
            GuestbookEntry e = entries.get(i);
            out.add(
                    new CommentSnapshot(
                            e.getId().toString(),
                            e.getAuthorUuid(),
                            e.getAuthorName(),
                            e.getMessage(),
                            e.getCreatedAtEpochMs()));
        }
        return out;
    }

    private UUID connectionIdFor(ServerPlayer player) {
        Object conn = player.connection != null ? player.connection.connection : player;
        synchronized (connectionIds) {
            return connectionIds.computeIfAbsent(conn, ignored -> UUID.randomUUID());
        }
    }

    static void handleHello(ServerPlayer player, LandmarkNetwork.C2SHelloPacket msg) {
        LandmarkServerRuntime runtime = active;
        if (runtime == null || !LandmarkNetwork.isPlayerChannelPresent(player)) {
            return;
        }
        UUID connId = runtime.connectionIdFor(player);
        boolean enabled = isRemoteCameraEnabled();
        runtime.sessions.setFeatureEnabled(enabled);
        runtime.sessions.registerClientHello(
                player.getUUID(),
                connId,
                msg.protocolVersion(),
                msg.supportsRemoteCamera(),
                msg.supportsJpeg());
        if (runtime.sessions.supportsLandmark(player.getUUID(), connId)) {
            LandmarkNetwork.sendToPlayer(
                    player,
                    new LandmarkNetwork.S2CCapabilitiesPacket(
                            enabled,
                            LandmarkPhotoSpec.MAX_PHOTO_BYTES,
                            LandmarkPhotoSpec.CHUNK_SIZE,
                            LandmarkPhotoSpec.TARGET_WIDTH,
                            LandmarkPhotoSpec.TARGET_HEIGHT));
        }
    }

    static void handleRequestTicket(ServerPlayer player, BlockPos pos) {
        LandmarkServerRuntime runtime = active;
        if (runtime == null) {
            return;
        }
        UUID connId = runtime.connectionIdFor(player);
        if (!runtime.sessions.supportsLandmark(player.getUUID(), connId)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (!level.isLoaded(pos) || player.distanceToSqr(pos.getCenter()) > OPEN_REACH_SQR) {
            sendTicketError(player, "TOO_FAR_FROM_DESK");
            return;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof GuestbookBlockEntity guestbook)) {
            sendTicketError(player, "DESK_NOT_FOUND");
            return;
        }
        UUID deskId = guestbook.ensureDeskId(level);
        String title = guestbook.getData().getTitle();
        TicketIssueResult issued =
                runtime.sessions.issueTicket(
                        player.getUUID(),
                        connId,
                        player.hasPermissions(2),
                        deskId,
                        title,
                        System.currentTimeMillis());
        if (!issued.ok()) {
            sendTicketError(player, issued.errorCode());
            return;
        }
        var t = issued.ticket();
        LandmarkNetwork.sendToPlayer(
                player,
                new LandmarkNetwork.S2CTicketPacket(
                        true,
                        t.ticketId(),
                        t.deskId(),
                        t.dimension(),
                        BlockPos.of(t.posLong()),
                        t.deskTitle(),
                        t.expiresAtMs(),
                        issued.existingPhotoSha256(),
                        ""));
    }

    static void handleUploadBegin(ServerPlayer player, LandmarkNetwork.C2SUploadBeginPacket msg) {
        LandmarkServerRuntime runtime = active;
        if (runtime == null) {
            return;
        }
        UUID connId = runtime.connectionIdFor(player);
        if (!runtime.sessions.supportsLandmark(player.getUUID(), connId)) {
            return;
        }
        UploadAck ack =
                runtime.sessions.beginUpload(
                        player.getUUID(),
                        connId,
                        player.hasPermissions(2),
                        msg.ticketId(),
                        msg.sha256(),
                        msg.mime(),
                        msg.totalBytes(),
                        msg.chunkCount(),
                        msg.width(),
                        msg.height(),
                        System.currentTimeMillis(),
                        runtime::verifyDeskIfChunkLoaded);
        sendAck(player, ack);
    }

    static void handleUploadChunk(ServerPlayer player, LandmarkNetwork.C2SUploadChunkPacket msg) {
        LandmarkServerRuntime runtime = active;
        if (runtime == null) {
            return;
        }
        UUID connId = runtime.connectionIdFor(player);
        if (!runtime.sessions.supportsLandmark(player.getUUID(), connId)) {
            return;
        }
        UploadAck ack =
                runtime.sessions.receiveChunk(
                        player.getUUID(),
                        connId,
                        msg.ticketId(),
                        msg.chunkIndex(),
                        msg.payload(),
                        System.currentTimeMillis());
        sendAck(player, ack);
    }

    static void handleUploadCommit(ServerPlayer player, LandmarkNetwork.C2SUploadCommitPacket msg) {
        LandmarkServerRuntime runtime = active;
        if (runtime == null) {
            return;
        }
        UUID connId = runtime.connectionIdFor(player);
        if (!runtime.sessions.supportsLandmark(player.getUUID(), connId)) {
            return;
        }
        long now = System.currentTimeMillis();
        PreparedCommit prepared =
                runtime.sessions.prepareCommit(
                        player.getUUID(),
                        connId,
                        player.hasPermissions(2),
                        msg.ticketId(),
                        msg.sha256(),
                        now,
                        runtime::verifyDeskIfChunkLoaded);
        if (prepared.immediateReply()) {
            sendAck(player, prepared.immediateAck());
            return;
        }
        UUID playerUuid = player.getUUID();
        runtime.verifyWorker.execute(
                () -> {
                    var verified = runtime.sessions.verifyAndStoreOnWorker(prepared);
                    runtime.server.execute(
                            () -> {
                                if (active != runtime) {
                                    return;
                                }
                                ServerPlayer livePlayer =
                                        runtime.server.getPlayerList().getPlayer(playerUuid);
                                UploadAck finalAck =
                                        runtime.sessions.finalizeCommit(
                                                prepared,
                                                verified,
                                                System.currentTimeMillis(),
                                                runtime::verifyDeskIfChunkLoaded);
                                if (livePlayer != null
                                        && runtime.sessions.supportsLandmark(playerUuid, connId)) {
                                    sendAck(livePlayer, finalAck);
                                }
                            });
                });
    }

    static void handleUploadCancel(ServerPlayer player, UUID ticketId) {
        LandmarkServerRuntime runtime = active;
        if (runtime == null) {
            return;
        }
        UUID connId = runtime.connectionIdFor(player);
        if (!runtime.sessions.supportsLandmark(player.getUUID(), connId)) {
            return;
        }
        runtime.sessions.cancelUpload(player.getUUID(), connId, ticketId);
    }

    static void handleQueryDeskLandmark(ServerPlayer player, BlockPos pos) {
        LandmarkServerRuntime runtime = active;
        if (runtime == null) {
            return;
        }
        UUID connId = runtime.connectionIdFor(player);
        if (!runtime.sessions.supportsLandmark(player.getUUID(), connId)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (!level.isLoaded(pos) || player.distanceToSqr(pos.getCenter()) > OPEN_REACH_SQR) {
            return;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof GuestbookBlockEntity guestbook) || !guestbook.isOwnerOrAdmin(player)) {
            return;
        }
        UUID deskId = guestbook.ensureDeskId(level);
        UUID ownerUuid =
                guestbook.getData().getOwnerUuid() != null
                        ? guestbook.getData().getOwnerUuid()
                        : player.getUUID();
        String boundSha =
                runtime.ledger.core().find(deskId).map(DeskRecord::boundPhotoSha256).orElse("");
        if (!LandmarkManagerBridge.isAvailable()) {
            LandmarkNetwork.sendToPlayer(
                    player,
                    new LandmarkNetwork.S2CLandmarkDeskStatePacket(
                            pos, false, deskId, false, "", "", "", "", "snow", boundSha, 0, 3, true,
                            "", false, false));
            return;
        }
        UUID requesterId = player.getUUID();
        String fallbackTitle = guestbook.getData().getTitle();
        String fallbackMsg = guestbook.getData().getWelcomeMessage();
        runtime.publications
                .ownerState(deskId, ownerUuid)
                .thenAccept(
                        res ->
                                runtime.server.execute(
                                        () -> {
                                            if (active != runtime) return;
                                            ServerPlayer live =
                                                    runtime.server
                                                            .getPlayerList()
                                                            .getPlayer(requesterId);
                                            if (live == null
                                                    || !runtime.sessions.supportsLandmark(
                                                            requesterId, connId)) {
                                                return;
                                            }
                                            if (!res.ok()) {
                                                LandmarkNetwork.sendToPlayer(
                                                        live,
                                                        new LandmarkNetwork
                                                                .S2CLandmarkDeskStatePacket(
                                                                pos,
                                                                false,
                                                                deskId,
                                                                false,
                                                                "",
                                                                fallbackTitle,
                                                                fallbackMsg,
                                                                "",
                                                                "snow",
                                                                boundSha,
                                                                0,
                                                                3,
                                                                true,
                                                                res.error(),
                                                                true,
                                                                false));
                                                return;
                                            }
                                            var reg = res.findByDeskId(deskId);
                                            String effectiveSha =
                                                    !boundSha.isEmpty()
                                                            ? boundSha
                                                            : reg.map(
                                                                            LandmarkManagerBridge
                                                                                            .RegisteredDeskInfo
                                                                                    ::photoSha256)
                                                                    .orElse("");
                                            LandmarkNetwork.sendToPlayer(
                                                    live,
                                                    new LandmarkNetwork.S2CLandmarkDeskStatePacket(
                                                            pos,
                                                            true,
                                                            deskId,
                                                            reg.isPresent(),
                                                            reg.map(
                                                                            LandmarkManagerBridge
                                                                                            .RegisteredDeskInfo
                                                                                    ::landmarkId)
                                                                    .orElse(""),
                                                            reg.map(
                                                                            LandmarkManagerBridge
                                                                                            .RegisteredDeskInfo
                                                                                    ::title)
                                                                    .orElse(fallbackTitle),
                                                            reg.map(
                                                                            LandmarkManagerBridge
                                                                                            .RegisteredDeskInfo
                                                                                    ::message)
                                                                    .orElse(fallbackMsg),
                                                            reg.map(
                                                                            LandmarkManagerBridge
                                                                                            .RegisteredDeskInfo
                                                                                    ::sign)
                                                                    .orElse(""),
                                                            reg.map(
                                                                            LandmarkManagerBridge
                                                                                            .RegisteredDeskInfo
                                                                                    ::stamp)
                                                                    .orElse("snow"),
                                                            effectiveSha,
                                                            res.used(),
                                                            res.limit(),
                                                            res.readOnly(),
                                                            "",
                                                            false,
                                                            reg.map(r -> !r.photoSha256().isBlank())
                                                                    .orElse(false)));
                                        }));
    }

    static void handleSaveLandmark(ServerPlayer player, LandmarkNetwork.C2SSaveLandmarkPacket msg) {
        LandmarkServerRuntime runtime = active;
        if (runtime == null) return;
        UUID connId = runtime.connectionIdFor(player);
        if (!runtime.sessions.supportsLandmark(player.getUUID(), connId)) return;
        BlockPos pos = msg.pos();
        ServerLevel level = player.serverLevel();
        if (!level.isLoaded(pos) || player.distanceToSqr(pos.getCenter()) > OPEN_REACH_SQR) {
            return;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof GuestbookBlockEntity guestbook) || !guestbook.isOwnerOrAdmin(player)) {
            return;
        }
        UUID deskId = guestbook.ensureDeskId(level);
        if (!deskId.equals(msg.expectedDesk())) return;
        UUID ownerUuid =
                guestbook.getData().getOwnerUuid() != null
                        ? guestbook.getData().getOwnerUuid()
                        : player.getUUID();
        String ownerName =
                !guestbook.getData().getOwnerName().isBlank()
                        ? guestbook.getData().getOwnerName()
                        : player.getGameProfile().getName();
        Optional<DeskRecord> deskRec = runtime.ledger.core().find(deskId);
        // Server-authoritative photo binding: NEVER trust client-supplied photo hash!
        String photoSha =
                msg.includePhoto()
                        ? deskRec.map(DeskRecord::boundPhotoSha256).orElse("")
                        : "";
        long photoTs =
                !photoSha.isEmpty()
                        ? deskRec.map(DeskRecord::photoUpdatedAtMs).orElse(System.currentTimeMillis())
                        : 0L;
        String dim = level.dimension().location().toString();
        var entries = guestbook.getData().getEntries();
        var comments = buildCommentSnapshots(entries);
        UUID requesterId = player.getUUID();

        int notes = entries.size();
        runtime.publications
                .mutate(
                        deskId,
                        ownerUuid,
                        () ->
                                LandmarkManagerBridge.registerLandmark(
                                        deskId,
                                        ownerUuid,
                                        ownerName,
                                        msg.title(),
                                        msg.message(),
                                        msg.sign(),
                                        msg.stamp(),
                                        dim,
                                        pos.getX(),
                                        pos.getY(),
                                        pos.getZ(),
                                        photoSha,
                                        !photoSha.isEmpty() ? LandmarkPhotoSpec.MIME_JPEG : "",
                                        photoTs,
                                        notes,
                                        comments))
                .thenAccept(
                        res ->
                                runtime.server.execute(
                                        () -> {
                                            if (active != runtime) return;
                                            ServerPlayer live =
                                                    runtime.server
                                                            .getPlayerList()
                                                            .getPlayer(requesterId);
                                            if (live == null
                                                    || !runtime.sessions.supportsLandmark(
                                                            requesterId, connId)) {
                                                return;
                                            }
                                            if (!res.ok()) {
                                                LandmarkNetwork.sendToPlayer(
                                                        live,
                                                        new LandmarkNetwork
                                                                .S2CLandmarkDeskStatePacket(
                                                                pos,
                                                                true,
                                                                deskId,
                                                                res.registered(),
                                                                res.landmarkId(),
                                                                msg.title(),
                                                                msg.message(),
                                                                msg.sign(),
                                                                msg.stamp(),
                                                                deskRec.map(
                                                                                DeskRecord
                                                                                        ::boundPhotoSha256)
                                                                        .orElse(""),
                                                                res.used(),
                                                                res.limit(),
                                                                false,
                                                                res.error(),
                                                                true,
                                                                !res.photoSha256().isEmpty()));
                                                return;
                                            }
                                            LandmarkNetwork.sendToPlayer(
                                                    live,
                                                    new LandmarkNetwork.S2CLandmarkDeskStatePacket(
                                                            pos,
                                                            true,
                                                            deskId,
                                                            true,
                                                            res.landmarkId(),
                                                            msg.title(),
                                                            msg.message(),
                                                            msg.sign(),
                                                            msg.stamp(),
                                                            !photoSha.isEmpty()
                                                                    ? photoSha
                                                                    : deskRec.map(
                                                                                    DeskRecord
                                                                                            ::boundPhotoSha256)
                                                                            .orElse(""),
                                                            res.used(),
                                                            res.limit(),
                                                            false,
                                                            "已同步到旅人地标册",
                                                            false,
                                                            !photoSha.isEmpty()));
                                        }));
    }

    static void handleWithdrawLandmark(ServerPlayer player, BlockPos pos, UUID expectedDesk) {
        LandmarkServerRuntime runtime = active;
        if (runtime == null) return;
        UUID connId = runtime.connectionIdFor(player);
        if (!runtime.sessions.supportsLandmark(player.getUUID(), connId)) return;
        ServerLevel level = player.serverLevel();
        if (!level.isLoaded(pos) || player.distanceToSqr(pos.getCenter()) > OPEN_REACH_SQR) {
            return;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof GuestbookBlockEntity guestbook) || !guestbook.isOwnerOrAdmin(player)) {
            return;
        }
        UUID deskId = guestbook.ensureDeskId(level);
        if (!deskId.equals(expectedDesk)) return;
        UUID ownerUuid =
                guestbook.getData().getOwnerUuid() != null
                        ? guestbook.getData().getOwnerUuid()
                        : player.getUUID();
        String boundSha =
                runtime.ledger.core().find(deskId).map(DeskRecord::boundPhotoSha256).orElse("");
        UUID requesterId = player.getUUID();
        String title = guestbook.getData().getTitle();
        String msg = guestbook.getData().getWelcomeMessage();

        runtime.publications
                .mutate(
                        deskId,
                        ownerUuid,
                        () -> LandmarkManagerBridge.withdrawLandmark(deskId, ownerUuid))
                .thenAccept(
                        res ->
                                runtime.server.execute(
                                        () -> {
                                            if (active != runtime) return;
                                            ServerPlayer live =
                                                    runtime.server
                                                            .getPlayerList()
                                                            .getPlayer(requesterId);
                                            if (live == null
                                                    || !runtime.sessions.supportsLandmark(
                                                            requesterId, connId)) {
                                                return;
                                            }
                                            LandmarkNetwork.sendToPlayer(
                                                    live,
                                                    new LandmarkNetwork.S2CLandmarkDeskStatePacket(
                                                            pos,
                                                            true,
                                                            deskId,
                                                            res.registered(),
                                                            res.landmarkId(),
                                                            title,
                                                            msg,
                                                            "",
                                                            "snow",
                                                            boundSha,
                                                            res.used(),
                                                            res.limit(),
                                                            false,
                                                            res.ok()
                                                                    ? "已从地标册撤下（来客台留言已保留）"
                                                                    : res.error(),
                                                            !res.ok(),
                                                            !res.photoSha256().isEmpty()));
                                        }));
    }

    static void handlePhotoDownloadRequest(
            ServerPlayer player, LandmarkNetwork.C2SPhotoDownloadRequestPacket msg) {
        LandmarkServerRuntime runtime = active;
        if (runtime == null || msg == null || msg.requestId() == null) {
            return;
        }
        UUID playerUuid = player.getUUID();
        UUID connId = runtime.connectionIdFor(player);
        if (!runtime.sessions.supportsLandmark(playerUuid, connId)) {
            return;
        }
        if (!runtime.downloadService.tryAcquireSlot(playerUuid, System.currentTimeMillis())) {
            sendDownloadDenied(player, msg.requestId(), "RATE_LIMITED");
            return;
        }

        boolean isAdmin = player.hasPermissions(2);
        if (msg.mode() == LandmarkPhotoDownloadService.MODE_OWNER_DESK) {
            UUID deskUuid;
            try {
                deskUuid = UUID.fromString(msg.targetId());
            } catch (IllegalArgumentException invalid) {
                runtime.downloadService.releaseSlot(playerUuid);
                sendDownloadDenied(player, msg.requestId(), "INVALID_DESK");
                return;
            }
            runtime.verifyWorker.execute(
                    () -> {
                        DownloadPlan plan =
                                runtime.downloadService.planOwnerPreview(
                                        runtime, deskUuid, playerUuid, isAdmin, msg.expectedSha256());
                        deliverDownloadPlan(runtime, playerUuid, connId, msg.requestId(), plan);
                    });
            return;
        }

        if (msg.mode() == LandmarkPhotoDownloadService.MODE_PUBLIC_LANDMARK) {
            // NEVER trust client parameters: authorize with Manager first!
            LandmarkManagerBridge.authorizePhoto(
                            msg.archiveId(), msg.targetId(), msg.expectedSha256())
                    .whenComplete(
                            (auth, err) -> {
                                if (err != null || auth == null || !auth.authorized()) {
                                    deliverDownloadPlan(
                                            runtime,
                                            playerUuid,
                                            connId,
                                            msg.requestId(),
                                            DownloadPlan.denied(
                                                    auth != null && !auth.reason().isEmpty()
                                                            ? auth.reason()
                                                            : "UNAUTHORIZED"));
                                    return;
                                }
                                runtime.verifyWorker.execute(
                                        () -> {
                                            DownloadPlan plan =
                                                    runtime.downloadService
                                                            .planAuthorizedPublicPhoto(
                                                                    runtime,
                                                                    auth,
                                                                    msg.expectedSha256());
                                            deliverDownloadPlan(
                                                    runtime,
                                                    playerUuid,
                                                    connId,
                                                    msg.requestId(),
                                                    plan);
                                        });
                            });
            return;
        }

        runtime.downloadService.releaseSlot(playerUuid);
        sendDownloadDenied(player, msg.requestId(), "INVALID_MODE");
    }

    private static void deliverDownloadPlan(
            LandmarkServerRuntime runtime,
            UUID playerUuid,
            UUID connId,
            UUID requestId,
            DownloadPlan plan) {
        runtime.server.execute(
                () -> {
                    runtime.downloadService.releaseSlot(playerUuid);
                    if (active != runtime) {
                        return;
                    }
                    ServerPlayer live = runtime.server.getPlayerList().getPlayer(playerUuid);
                    if (live == null || !runtime.sessions.supportsLandmark(playerUuid, connId)) {
                        return;
                    }
                    if (!plan.ok()) {
                        sendDownloadDenied(live, requestId, plan.errorCode());
                        return;
                    }
                    LandmarkNetwork.sendToPlayer(
                            live,
                            new LandmarkNetwork.S2CPhotoDownloadMetaPacket(
                                    requestId,
                                    true,
                                    plan.totalBytes(),
                                    plan.chunks().size(),
                                    plan.sha256(),
                                    plan.mime(),
                                    ""));
                    for (int i = 0; i < plan.chunks().size(); i++) {
                        LandmarkNetwork.sendToPlayer(
                                live,
                                new LandmarkNetwork.S2CPhotoDownloadChunkPacket(
                                        requestId, i, plan.chunks().get(i)));
                    }
                });
    }

    private static void sendDownloadDenied(ServerPlayer player, UUID requestId, String errorCode) {
        LandmarkNetwork.sendToPlayer(
                player,
                new LandmarkNetwork.S2CPhotoDownloadMetaPacket(
                        requestId, false, 0, 0, "", "", errorCode));
    }

    /**
     * Checks live block state ONLY when the origin chunk is already loaded. Never forces chunk load
     * and never rejects solely because the player is far away or the chunk unloaded.
     */
    private boolean verifyDeskIfChunkLoaded(DeskRecord record, UUID actorUuid, boolean isAdmin) {
        ResourceLocation dimId = ResourceLocation.tryParse(record.dimension());
        if (dimId == null) {
            return false;
        }
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimId));
        if (level == null) {
            return false;
        }
        BlockPos pos = BlockPos.of(record.posLong());
        if (!level.isLoaded(pos)) {
            // Chunk is unloaded -> trust persistent ledger without forcing chunk load.
            return true;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof GuestbookBlockEntity guestbook)) {
            ledger.core()
                    .reconcileLoadedBlock(
                            record.deskId(),
                            record.dimension(),
                            record.posLong(),
                            false,
                            null,
                            System.currentTimeMillis());
            publications.remove(record.deskId(), "replaced");
            return false;
        }
        UUID liveDeskId = guestbook.getData().getDeskId();
        UUID liveOwner = guestbook.getData().getOwnerUuid();
        boolean matches = record.deskId().equals(liveDeskId);
        if (!matches) {
            ledger.core()
                    .reconcileLoadedBlock(
                            record.deskId(),
                            record.dimension(),
                            record.posLong(),
                            false,
                            liveOwner,
                            System.currentTimeMillis());
            publications.remove(record.deskId(), "replaced");
            return false;
        }
        if (!java.util.Objects.equals(record.ownerUuid(), liveOwner)) {
            ledger.core()
                    .reconcileLoadedBlock(
                            record.deskId(),
                            record.dimension(),
                            record.posLong(),
                            true,
                            liveOwner,
                            System.currentTimeMillis());
            publications.remove(record.deskId(), "ownerChanged");
            return false;
        }
        return isAdmin || (liveOwner != null && liveOwner.equals(actorUuid));
    }

    private static void sendTicketError(ServerPlayer player, String errorCode) {
        LandmarkNetwork.sendToPlayer(
                player,
                new LandmarkNetwork.S2CTicketPacket(
                        false, null, null, "", BlockPos.ZERO, "", 0L, "", errorCode));
    }

    private static void sendAck(ServerPlayer player, UploadAck ack) {
        LandmarkNetwork.sendToPlayer(
                player,
                new LandmarkNetwork.S2CUploadAckPacket(
                        ack.ticketId(),
                        ack.status(),
                        ack.nextChunkIndex(),
                        ack.sha256(),
                        ack.errorCode()));
    }

    @Override
    public Optional<DeskRecord> findDesk(UUID deskId) {
        return ledger.core().find(deskId);
    }

    @Override
    public Optional<PhotoBlob> readPhotoForOwner(
            UUID deskId, UUID actorUuid, boolean isAdmin, String expectedSha256) {
        Optional<DeskRecord> found = ledger.core().find(deskId);
        if (found.isEmpty() || !found.get().active()) {
            return Optional.empty();
        }
        DeskRecord desk = found.get();
        if (!isAdmin && (desk.ownerUuid() == null || !desk.ownerUuid().equals(actorUuid))) {
            return Optional.empty();
        }
        String norm = LandmarkPhotoSpec.normalizeSha256(expectedSha256);
        if (norm.isEmpty() || !norm.equals(desk.boundPhotoSha256())) {
            return Optional.empty();
        }
        return store.readVerified(norm).map(bytes -> new PhotoBlob(norm, desk.boundPhotoMime(), bytes));
    }

    @Override
    public Optional<PhotoBlob> readPhotoForPublishedLandmark(UUID deskId, String expectedSha256) {
        Optional<DeskRecord> found = ledger.core().find(deskId);
        if (found.isEmpty() || !found.get().active()) {
            return Optional.empty();
        }
        DeskRecord desk = found.get();
        String norm = LandmarkPhotoSpec.normalizeSha256(expectedSha256);
        if (norm.isEmpty() || !norm.equals(desk.boundPhotoSha256())) {
            return Optional.empty();
        }
        return store.readVerified(norm).map(bytes -> new PhotoBlob(norm, desk.boundPhotoMime(), bytes));
    }

    @Override
    public Optional<PhotoBlob> readPhotoForArchivedLandmark(String expectedSha256) {
        String norm = LandmarkPhotoSpec.normalizeSha256(expectedSha256);
        if (norm.isEmpty()) {
            return Optional.empty();
        }
        return store.readVerified(norm)
                .map(bytes -> new PhotoBlob(norm, LandmarkPhotoSpec.MIME_JPEG, bytes));
    }
}
