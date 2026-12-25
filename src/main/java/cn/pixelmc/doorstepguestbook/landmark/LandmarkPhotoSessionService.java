package cn.pixelmc.doorstepguestbook.landmark;

import cn.pixelmc.doorstepguestbook.landmark.GuestbookDeskLedger.DeskRecord;
import cn.pixelmc.doorstepguestbook.landmark.GuestbookDeskLedger.LedgerCore;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure-Java server authority for landmark capability negotiation, one-time desk-bound photo
 * tickets, chunked uploads, rate limits, deduplication, and idempotent commits.
 */
public final class LandmarkPhotoSessionService {
    @FunctionalInterface
    public interface LoadedDeskVerifier {
        /**
         * Returns {@code true} if the desk chunk is NOT currently loaded (so offline ledger rules
         * apply) OR if it IS loaded and the live BlockEntity matches deskId + owner/admin rights.
         * Returns {@code false} if the loaded chunk contradicts the ledger (missing/replaced/revoked).
         */
        boolean verifyIfLoaded(DeskRecord ledgerRecord, UUID actorUuid, boolean isAdmin);
    }

    @FunctionalInterface
    public interface PhotoBoundListener {
        void onPhotoBound(DeskRecord updatedDesk, UUID actorUuid);
    }

    public record ClientCapability(
            UUID playerUuid,
            UUID connectionId,
            int protocolVersion,
            boolean supportsRemoteCamera,
            boolean supportsWebp) {}

    public enum TicketState {
        ISSUED,
        UPLOADING,
        COMMITTED,
        REVOKED
    }

    public record PhotoTicket(
            UUID ticketId,
            UUID serverBootNonce,
            UUID playerUuid,
            UUID connectionId,
            UUID deskId,
            String dimension,
            long posLong,
            long deskRevision,
            String deskTitle,
            long issuedAtMs,
            long expiresAtMs) {}

    public record TicketIssueResult(
            boolean ok, PhotoTicket ticket, String existingPhotoSha256, String errorCode) {
        public static TicketIssueResult ok(PhotoTicket ticket, String existingPhotoSha256) {
            return new TicketIssueResult(
                    true, ticket, existingPhotoSha256 == null ? "" : existingPhotoSha256, "");
        }

        public static TicketIssueResult fail(String errorCode) {
            return new TicketIssueResult(false, null, "", errorCode);
        }
    }

    public enum UploadAckStatus {
        READY,
        ALREADY_PRESENT,
        CHUNK_ACK,
        COMMITTED,
        REJECTED
    }

    public record UploadAck(
            UUID ticketId,
            UploadAckStatus status,
            int nextChunkIndex,
            String sha256,
            String errorCode) {
        public static UploadAck ok(
                UUID ticketId, UploadAckStatus status, int nextChunkIndex, String sha256) {
            return new UploadAck(ticketId, status, nextChunkIndex, sha256 == null ? "" : sha256, "");
        }

        public static UploadAck reject(UUID ticketId, String errorCode) {
            return new UploadAck(ticketId, UploadAckStatus.REJECTED, -1, "", errorCode);
        }
    }

    private static final class TicketEntry {
        final PhotoTicket ticket;
        TicketState state = TicketState.ISSUED;
        String committedSha256 = "";

        TicketEntry(PhotoTicket ticket) {
            this.ticket = ticket;
        }
    }

    private static final class UploadBuffer {
        final UUID ticketId;
        final UUID playerUuid;
        final String sha256;
        final String mime;
        final int totalBytes;
        final int chunkCount;
        final boolean fromDedupeCache;
        final byte[][] chunks;
        int receivedChunks;
        int bufferedBytes;
        long lastActivityMs;

        UploadBuffer(
                UUID ticketId,
                UUID playerUuid,
                String sha256,
                String mime,
                int totalBytes,
                int chunkCount,
                boolean fromDedupeCache,
                long nowMs) {
            this.ticketId = ticketId;
            this.playerUuid = playerUuid;
            this.sha256 = sha256;
            this.mime = mime;
            this.totalBytes = totalBytes;
            this.chunkCount = chunkCount;
            this.fromDedupeCache = fromDedupeCache;
            this.chunks = fromDedupeCache ? new byte[0][] : new byte[chunkCount][];
            this.lastActivityMs = nowMs;
        }
    }

    private static final class RateWindow {
        long lastBeginMs;
        long secondBucketStartMs;
        int chunksInBucket;
    }

    private final UUID serverBootNonce = UUID.randomUUID();
    private final LedgerCore ledger;
    private final LandmarkPhotoStore store;
    private volatile boolean featureEnabled = true;
    private volatile PhotoBoundListener photoBoundListener = (desk, actor) -> {};

    private final Map<UUID, ClientCapability> capabilitiesByPlayer = new HashMap<>();
    private final Map<UUID, TicketEntry> ticketsById = new HashMap<>();
    private final Map<UUID, UUID> activeTicketByPlayer = new HashMap<>();
    private final Map<UUID, UploadBuffer> uploadsByTicket = new HashMap<>();
    private final Map<UUID, RateWindow> ratesByPlayer = new HashMap<>();
    private int totalBufferedBytes;

    public LandmarkPhotoSessionService(LedgerCore ledger, LandmarkPhotoStore store) {
        this.ledger = ledger;
        this.store = store;
    }

    public UUID serverBootNonce() {
        return serverBootNonce;
    }

    public boolean isFeatureEnabled() {
        return featureEnabled;
    }

    public void setFeatureEnabled(boolean featureEnabled) {
        this.featureEnabled = featureEnabled;
    }

    public void setPhotoBoundListener(PhotoBoundListener listener) {
        this.photoBoundListener = listener == null ? (desk, actor) -> {} : listener;
    }

    /** Registers client capabilities from an explicit landmark hello handshake. */
    public synchronized ClientCapability registerClientHello(
            UUID playerUuid,
            UUID connectionId,
            int protocolVersion,
            boolean supportsRemoteCamera,
            boolean supportsWebp) {
        ClientCapability previous = capabilitiesByPlayer.get(playerUuid);
        if (previous != null && !previous.connectionId().equals(connectionId)) {
            revokePlayerSessions(playerUuid);
        }
        ClientCapability cap =
                new ClientCapability(
                        playerUuid,
                        connectionId,
                        protocolVersion,
                        supportsRemoteCamera,
                        supportsWebp);
        capabilitiesByPlayer.put(playerUuid, cap);
        return cap;
    }

    /** Strictly gates sending any landmark-channel packet so legacy clients never get unknown packets. */
    public synchronized boolean supportsLandmark(UUID playerUuid, UUID connectionId) {
        ClientCapability cap = capabilitiesByPlayer.get(playerUuid);
        return cap != null
                && cap.connectionId().equals(connectionId)
                && cap.protocolVersion() == LandmarkPhotoSpec.PROTOCOL_VERSION;
    }

    public synchronized boolean supportsRemoteCamera(UUID playerUuid, UUID connectionId) {
        ClientCapability cap = capabilitiesByPlayer.get(playerUuid);
        return supportsLandmark(playerUuid, connectionId) && cap.supportsRemoteCamera();
    }

    public synchronized void onPlayerDisconnect(UUID playerUuid) {
        capabilitiesByPlayer.remove(playerUuid);
        ratesByPlayer.remove(playerUuid);
        revokePlayerSessions(playerUuid);
    }

    public synchronized void onDeskInvalidated(UUID deskId) {
        if (deskId == null) {
            return;
        }
        for (TicketEntry entry : ticketsById.values()) {
            if (entry.ticket.deskId().equals(deskId) && entry.state != TicketState.COMMITTED) {
                entry.state = TicketState.REVOKED;
                releaseUploadBuffer(entry.ticket.ticketId());
            }
        }
    }

    public synchronized TicketIssueResult issueTicket(
            UUID playerUuid,
            UUID connectionId,
            boolean isAdmin,
            UUID deskId,
            String deskTitle,
            long nowMs) {
        if (!featureEnabled) {
            return TicketIssueResult.fail("FEATURE_DISABLED");
        }
        if (!supportsRemoteCamera(playerUuid, connectionId)) {
            return TicketIssueResult.fail("CAPABILITY_NOT_NEGOTIATED");
        }
        Optional<DeskRecord> found = ledger.find(deskId);
        if (found.isEmpty() || !found.get().active()) {
            return TicketIssueResult.fail("DESK_NOT_FOUND");
        }
        DeskRecord desk = found.get();
        if (!isAdmin && (desk.ownerUuid() == null || !desk.ownerUuid().equals(playerUuid))) {
            return TicketIssueResult.fail("NO_PERMISSION");
        }

        // Replace any prior unconsumed ticket for this player so only one active capture exists.
        UUID priorId = activeTicketByPlayer.get(playerUuid);
        if (priorId != null) {
            TicketEntry prior = ticketsById.get(priorId);
            if (prior != null && prior.state != TicketState.COMMITTED) {
                prior.state = TicketState.REVOKED;
                releaseUploadBuffer(priorId);
            }
        }

        PhotoTicket ticket =
                new PhotoTicket(
                        UUID.randomUUID(),
                        serverBootNonce,
                        playerUuid,
                        connectionId,
                        desk.deskId(),
                        desk.dimension(),
                        desk.posLong(),
                        desk.revision(),
                        deskTitle == null ? "" : deskTitle,
                        nowMs,
                        nowMs + LandmarkPhotoSpec.TICKET_TTL_MS);
        ticketsById.put(ticket.ticketId(), new TicketEntry(ticket));
        activeTicketByPlayer.put(playerUuid, ticket.ticketId());
        return TicketIssueResult.ok(ticket, desk.boundPhotoSha256());
    }

    public synchronized UploadAck beginUpload(
            UUID playerUuid,
            UUID connectionId,
            boolean isAdmin,
            UUID ticketId,
            String declaredSha256,
            String declaredMime,
            int totalBytes,
            int chunkCount,
            int width,
            int height,
            long nowMs,
            LoadedDeskVerifier loadedDeskVerifier) {
        TicketEntry entry = ticketsById.get(ticketId);
        String normSha = LandmarkPhotoSpec.normalizeSha256(declaredSha256);
        String ticketError = validateTicketAccess(entry, playerUuid, connectionId, isAdmin, nowMs);
        if (ticketError != null) {
            if ("TICKET_ALREADY_USED".equals(ticketError)
                    && entry != null
                    && !normSha.isEmpty()
                    && normSha.equals(entry.committedSha256)) {
                return UploadAck.ok(ticketId, UploadAckStatus.COMMITTED, 0, entry.committedSha256);
            }
            return UploadAck.reject(ticketId, ticketError);
        }

        RateWindow rate = ratesByPlayer.computeIfAbsent(playerUuid, k -> new RateWindow());
        if (rate.lastBeginMs > 0L && nowMs - rate.lastBeginMs < LandmarkPhotoSpec.MIN_BEGIN_INTERVAL_MS) {
            return UploadAck.reject(ticketId, "RATE_LIMITED");
        }
        rate.lastBeginMs = nowMs;

        if (!LandmarkPhotoSpec.isValidSha256(normSha)) {
            return UploadAck.reject(ticketId, "INVALID_SHA256");
        }
        if (!LandmarkPhotoSpec.isAllowedMime(declaredMime)) {
            return UploadAck.reject(ticketId, "UNSUPPORTED_MIME");
        }
        if (width != LandmarkPhotoSpec.TARGET_WIDTH || height != LandmarkPhotoSpec.TARGET_HEIGHT) {
            return UploadAck.reject(ticketId, "INVALID_DIMENSIONS");
        }
        if (totalBytes < LandmarkPhotoSpec.MIN_PHOTO_BYTES
                || totalBytes > LandmarkPhotoSpec.MAX_PHOTO_BYTES) {
            return UploadAck.reject(ticketId, "INVALID_SIZE");
        }
        int expectedChunks = LandmarkPhotoSpec.expectedChunkCount(totalBytes);
        if (chunkCount <= 0
                || chunkCount > LandmarkPhotoSpec.MAX_CHUNK_COUNT
                || chunkCount != expectedChunks) {
            return UploadAck.reject(ticketId, "INVALID_CHUNK_COUNT");
        }

        String deskError = verifyDeskStillValid(entry.ticket, playerUuid, isAdmin, loadedDeskVerifier);
        if (deskError != null) {
            entry.state = TicketState.REVOKED;
            releaseUploadBuffer(ticketId);
            return UploadAck.reject(ticketId, deskError);
        }

        releaseUploadBuffer(ticketId);

        // Privacy-safe deduplication fast path: NEVER probe arbitrary global hashes as an oracle
        // for other players' private photos. Only allow instant dedupe when the hash already
        // belongs to this exact desk (e.g. re-confirming the desk's existing photo).
        DeskRecord currentDesk = ledger.find(entry.ticket.deskId()).orElse(null);
        boolean sameDeskExistingPhoto =
                currentDesk != null
                        && !currentDesk.boundPhotoSha256().isEmpty()
                        && currentDesk.boundPhotoSha256().equals(normSha)
                        && store.matches(normSha, declaredMime, totalBytes);
        if (sameDeskExistingPhoto) {
            UploadBuffer dedupeBuf =
                    new UploadBuffer(
                            ticketId, playerUuid, normSha, declaredMime, totalBytes, 0, true, nowMs);
            uploadsByTicket.put(ticketId, dedupeBuf);
            entry.state = TicketState.UPLOADING;
            return UploadAck.ok(ticketId, UploadAckStatus.ALREADY_PRESENT, 0, normSha);
        }

        if (totalBufferedBytes + totalBytes > LandmarkPhotoSpec.MAX_INFLIGHT_TOTAL_BYTES) {
            return UploadAck.reject(ticketId, "SERVER_UPLOAD_BUSY");
        }

        UploadBuffer buffer =
                new UploadBuffer(
                        ticketId,
                        playerUuid,
                        normSha,
                        declaredMime,
                        totalBytes,
                        chunkCount,
                        false,
                        nowMs);
        uploadsByTicket.put(ticketId, buffer);
        entry.state = TicketState.UPLOADING;
        return UploadAck.ok(ticketId, UploadAckStatus.READY, 0, normSha);
    }

    public synchronized UploadAck receiveChunk(
            UUID playerUuid,
            UUID connectionId,
            UUID ticketId,
            int chunkIndex,
            byte[] payload,
            long nowMs) {
        TicketEntry entry = ticketsById.get(ticketId);
        if (entry == null
                || entry.state != TicketState.UPLOADING
                || !entry.ticket.playerUuid().equals(playerUuid)
                || !entry.ticket.connectionId().equals(connectionId)
                || nowMs > entry.ticket.expiresAtMs()) {
            return UploadAck.reject(ticketId, "INVALID_UPLOAD_SESSION");
        }

        RateWindow rate = ratesByPlayer.computeIfAbsent(playerUuid, k -> new RateWindow());
        if (nowMs - rate.secondBucketStartMs >= 1_000L) {
            rate.secondBucketStartMs = nowMs;
            rate.chunksInBucket = 0;
        }
        if (++rate.chunksInBucket > LandmarkPhotoSpec.MAX_CHUNKS_PER_SECOND) {
            return UploadAck.reject(ticketId, "CHUNK_RATE_LIMITED");
        }

        UploadBuffer buf = uploadsByTicket.get(ticketId);
        if (buf == null || buf.fromDedupeCache) {
            return UploadAck.reject(ticketId, "UPLOAD_NOT_STARTED");
        }
        if (chunkIndex < 0 || chunkIndex >= buf.chunkCount) {
            return UploadAck.reject(ticketId, "INVALID_CHUNK_INDEX");
        }
        if (payload == null || payload.length == 0 || payload.length > LandmarkPhotoSpec.CHUNK_SIZE) {
            return UploadAck.reject(ticketId, "INVALID_CHUNK_SIZE");
        }
        int expectedSize =
                chunkIndex == buf.chunkCount - 1
                        ? buf.totalBytes - chunkIndex * LandmarkPhotoSpec.CHUNK_SIZE
                        : LandmarkPhotoSpec.CHUNK_SIZE;
        if (payload.length != expectedSize) {
            return UploadAck.reject(ticketId, "CHUNK_LENGTH_MISMATCH");
        }

        byte[] existing = buf.chunks[chunkIndex];
        if (existing != null) {
            if (!Arrays.equals(existing, payload)) {
                return UploadAck.reject(ticketId, "CHUNK_CONFLICT");
            }
            buf.lastActivityMs = nowMs;
            return UploadAck.ok(ticketId, UploadAckStatus.CHUNK_ACK, firstMissingChunk(buf), buf.sha256);
        }

        if (totalBufferedBytes + payload.length > LandmarkPhotoSpec.MAX_INFLIGHT_TOTAL_BYTES) {
            return UploadAck.reject(ticketId, "SERVER_UPLOAD_BUSY");
        }

        buf.chunks[chunkIndex] = Arrays.copyOf(payload, payload.length);
        buf.receivedChunks++;
        buf.bufferedBytes += payload.length;
        totalBufferedBytes += payload.length;
        buf.lastActivityMs = nowMs;
        return UploadAck.ok(ticketId, UploadAckStatus.CHUNK_ACK, firstMissingChunk(buf), buf.sha256);
    }

    public record PreparedCommit(
            boolean immediateReply,
            UploadAck immediateAck,
            UUID ticketId,
            UUID playerUuid,
            UUID connectionId,
            boolean isAdmin,
            String mime,
            String sha256,
            byte[] assembledBytes) {
        public static PreparedCommit immediate(UploadAck ack) {
            return new PreparedCommit(true, ack, ack.ticketId(), null, null, false, "", "", null);
        }
    }

    /**
     * Phase 1 (main server thread): validates ticket, desk state, and extracts assembled bytes so
     * heavy full JPEG decode + SHA-256 verification can run on a bounded background worker thread.
     */
    public synchronized PreparedCommit prepareCommit(
            UUID playerUuid,
            UUID connectionId,
            boolean isAdmin,
            UUID ticketId,
            String declaredSha256,
            long nowMs,
            LoadedDeskVerifier loadedDeskVerifier) {
        TicketEntry entry = ticketsById.get(ticketId);
        String normSha = LandmarkPhotoSpec.normalizeSha256(declaredSha256);
        if (entry != null
                && entry.state == TicketState.COMMITTED
                && entry.ticket.playerUuid().equals(playerUuid)
                && entry.ticket.connectionId().equals(connectionId)) {
            if (normSha.equals(entry.committedSha256)) {
                return PreparedCommit.immediate(
                        UploadAck.ok(ticketId, UploadAckStatus.COMMITTED, 0, entry.committedSha256));
            }
            return PreparedCommit.immediate(UploadAck.reject(ticketId, "TICKET_ALREADY_USED"));
        }

        String ticketError = validateTicketAccess(entry, playerUuid, connectionId, isAdmin, nowMs);
        if (ticketError != null) {
            return PreparedCommit.immediate(UploadAck.reject(ticketId, ticketError));
        }

        UploadBuffer buf = uploadsByTicket.get(ticketId);
        if (buf == null || !buf.sha256.equals(normSha)) {
            return PreparedCommit.immediate(UploadAck.reject(ticketId, "UPLOAD_MISMATCH"));
        }

        String deskError = verifyDeskStillValid(entry.ticket, playerUuid, isAdmin, loadedDeskVerifier);
        if (deskError != null) {
            entry.state = TicketState.REVOKED;
            releaseUploadBuffer(ticketId);
            return PreparedCommit.immediate(UploadAck.reject(ticketId, deskError));
        }

        byte[] assembled;
        if (buf.fromDedupeCache) {
            // Null indicates a same-desk metadata hit, never a successful commit on its own.
            assembled = null;
        } else {
            if (buf.receivedChunks != buf.chunkCount) {
                return PreparedCommit.immediate(UploadAck.reject(ticketId, "INCOMPLETE_UPLOAD"));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(buf.totalBytes);
            for (byte[] part : buf.chunks) {
                if (part == null) {
                    return PreparedCommit.immediate(UploadAck.reject(ticketId, "INCOMPLETE_UPLOAD"));
                }
                out.write(part, 0, part.length);
            }
            assembled = out.toByteArray();
        }
        String mime = buf.mime;
        String sha = buf.sha256;
        releaseUploadBuffer(ticketId);
        return new PreparedCommit(
                false, null, ticketId, playerUuid, connectionId, isAdmin, mime, sha, assembled);
    }

    /**
     * Phase 2 (background worker thread): runs strict container + full ImageIO decode + SHA-256
     * verification and writes verified bytes atomically to the content-addressed store.
     */
    public LandmarkPhotoSpec.VerificationResult verifyAndStoreOnWorker(PreparedCommit prepared) {
        if (prepared.assembledBytes() == null) {
            if (store.readVerified(prepared.sha256()).isEmpty()) {
                return LandmarkPhotoSpec.VerificationResult.fail("CACHE_EXPIRED_RETRY");
            }
            return LandmarkPhotoSpec.VerificationResult.ok(
                    prepared.mime(),
                    LandmarkPhotoSpec.TARGET_WIDTH,
                    LandmarkPhotoSpec.TARGET_HEIGHT,
                    prepared.sha256());
        }
        try {
            return store.verifyAndPut(
                    prepared.sha256(), prepared.mime(), prepared.assembledBytes());
        } catch (IOException io) {
            return LandmarkPhotoSpec.VerificationResult.fail("STORE_IO_ERROR");
        }
    }

    /**
     * Phase 3 (main server thread): re-checks live ticket/desk validity after worker completion and
     * atomically binds the verified photo to the origin desk ledger record.
     */
    public synchronized UploadAck finalizeCommit(
            PreparedCommit prepared,
            LandmarkPhotoSpec.VerificationResult verified,
            long nowMs,
            LoadedDeskVerifier loadedDeskVerifier) {
        UUID ticketId = prepared.ticketId();
        if (!verified.ok()) {
            return UploadAck.reject(ticketId, verified.errorCode());
        }
        TicketEntry entry = ticketsById.get(ticketId);
        if (entry != null
                && entry.state == TicketState.COMMITTED
                && entry.ticket.playerUuid().equals(prepared.playerUuid())
                && entry.ticket.connectionId().equals(prepared.connectionId())) {
            if (verified.sha256().equals(entry.committedSha256)) {
                return UploadAck.ok(ticketId, UploadAckStatus.COMMITTED, 0, entry.committedSha256);
            }
            return UploadAck.reject(ticketId, "TICKET_ALREADY_USED");
        }
        String ticketError =
                validateTicketAccess(
                        entry,
                        prepared.playerUuid(),
                        prepared.connectionId(),
                        prepared.isAdmin(),
                        nowMs);
        if (ticketError != null) {
            return UploadAck.reject(ticketId, ticketError);
        }
        String deskError =
                verifyDeskStillValid(
                        entry.ticket,
                        prepared.playerUuid(),
                        prepared.isAdmin(),
                        loadedDeskVerifier);
        if (deskError != null) {
            entry.state = TicketState.REVOKED;
            return UploadAck.reject(ticketId, deskError);
        }
        Optional<DeskRecord> bound =
                ledger.bindPhoto(
                        entry.ticket.deskId(),
                        entry.ticket.deskRevision(),
                        prepared.playerUuid(),
                        prepared.isAdmin(),
                        verified.sha256(),
                        verified.mime(),
                        nowMs);
        if (bound.isEmpty()) {
            entry.state = TicketState.REVOKED;
            return UploadAck.reject(ticketId, "DESK_CHANGED_OR_REVOKED");
        }
        entry.state = TicketState.COMMITTED;
        entry.committedSha256 = verified.sha256();
        photoBoundListener.onPhotoBound(bound.get(), prepared.playerUuid());
        return UploadAck.ok(ticketId, UploadAckStatus.COMMITTED, 0, verified.sha256());
    }

    /** Synchronous convenience wrapper (used by unit checks). */
    public UploadAck commitUpload(
            UUID playerUuid,
            UUID connectionId,
            boolean isAdmin,
            UUID ticketId,
            String declaredSha256,
            long nowMs,
            LoadedDeskVerifier loadedDeskVerifier) {
        PreparedCommit prepared =
                prepareCommit(
                        playerUuid,
                        connectionId,
                        isAdmin,
                        ticketId,
                        declaredSha256,
                        nowMs,
                        loadedDeskVerifier);
        if (prepared.immediateReply()) {
            return prepared.immediateAck();
        }
        var verified = verifyAndStoreOnWorker(prepared);
        return finalizeCommit(prepared, verified, nowMs, loadedDeskVerifier);
    }

    public synchronized void cancelUpload(UUID playerUuid, UUID connectionId, UUID ticketId) {
        TicketEntry entry = ticketsById.get(ticketId);
        if (entry == null
                || !entry.ticket.playerUuid().equals(playerUuid)
                || !entry.ticket.connectionId().equals(connectionId)) {
            return;
        }
        if (entry.state != TicketState.COMMITTED) {
            entry.state = TicketState.REVOKED;
        }
        releaseUploadBuffer(ticketId);
    }

    public synchronized void pruneExpired(long nowMs) {
        Iterator<Map.Entry<UUID, UploadBuffer>> upIt = uploadsByTicket.entrySet().iterator();
        while (upIt.hasNext()) {
            UploadBuffer buf = upIt.next().getValue();
            TicketEntry entry = ticketsById.get(buf.ticketId);
            boolean expired =
                    entry == null
                            || nowMs > entry.ticket.expiresAtMs()
                            || nowMs - buf.lastActivityMs > LandmarkPhotoSpec.UPLOAD_IDLE_TIMEOUT_MS;
            if (expired) {
                totalBufferedBytes = Math.max(0, totalBufferedBytes - buf.bufferedBytes);
                upIt.remove();
            }
        }
        Iterator<Map.Entry<UUID, TicketEntry>> tkIt = ticketsById.entrySet().iterator();
        while (tkIt.hasNext()) {
            TicketEntry entry = tkIt.next().getValue();
            if (nowMs > entry.ticket.expiresAtMs() + 60_000L) {
                activeTicketByPlayer.remove(entry.ticket.playerUuid(), entry.ticket.ticketId());
                releaseUploadBuffer(entry.ticket.ticketId());
                tkIt.remove();
            }
        }
    }

    public synchronized int totalBufferedBytes() {
        return totalBufferedBytes;
    }

    private String validateTicketAccess(
            TicketEntry entry, UUID playerUuid, UUID connectionId, boolean isAdmin, long nowMs) {
        if (!featureEnabled) {
            return "FEATURE_DISABLED";
        }
        if (!supportsRemoteCamera(playerUuid, connectionId)) {
            return "CAPABILITY_NOT_NEGOTIATED";
        }
        if (entry == null) {
            return "TICKET_NOT_FOUND";
        }
        if (!entry.ticket.serverBootNonce().equals(serverBootNonce)) {
            return "SERVER_CHANGED";
        }
        if (!entry.ticket.playerUuid().equals(playerUuid)) {
            return "TICKET_PLAYER_MISMATCH";
        }
        if (!entry.ticket.connectionId().equals(connectionId)) {
            return "SESSION_CHANGED";
        }
        if (entry.state == TicketState.COMMITTED) {
            return "TICKET_ALREADY_USED";
        }
        if (entry.state == TicketState.REVOKED) {
            return "TICKET_REVOKED";
        }
        if (nowMs > entry.ticket.expiresAtMs()) {
            entry.state = TicketState.REVOKED;
            releaseUploadBuffer(entry.ticket.ticketId());
            return "TICKET_EXPIRED";
        }
        return null;
    }

    private String verifyDeskStillValid(
            PhotoTicket ticket,
            UUID actorUuid,
            boolean isAdmin,
            LoadedDeskVerifier loadedDeskVerifier) {
        Optional<DeskRecord> found = ledger.find(ticket.deskId());
        if (found.isEmpty() || !found.get().active()) {
            return "DESK_REMOVED";
        }
        DeskRecord desk = found.get();
        if (desk.revision() != ticket.deskRevision()) {
            return "DESK_MODIFIED";
        }
        if (!isAdmin && (desk.ownerUuid() == null || !desk.ownerUuid().equals(actorUuid))) {
            return "NO_PERMISSION";
        }
        if (loadedDeskVerifier != null && !loadedDeskVerifier.verifyIfLoaded(desk, actorUuid, isAdmin)) {
            return "DESK_MISMATCH";
        }
        return null;
    }

    private void revokePlayerSessions(UUID playerUuid) {
        activeTicketByPlayer.remove(playerUuid);
        for (TicketEntry entry : ticketsById.values()) {
            if (entry.ticket.playerUuid().equals(playerUuid) && entry.state != TicketState.COMMITTED) {
                entry.state = TicketState.REVOKED;
                releaseUploadBuffer(entry.ticket.ticketId());
            }
        }
    }

    private void releaseUploadBuffer(UUID ticketId) {
        UploadBuffer removed = uploadsByTicket.remove(ticketId);
        if (removed != null) {
            totalBufferedBytes = Math.max(0, totalBufferedBytes - removed.bufferedBytes);
        }
    }

    private static int firstMissingChunk(UploadBuffer buf) {
        for (int i = 0; i < buf.chunkCount; i++) {
            if (buf.chunks[i] == null) {
                return i;
            }
        }
        return buf.chunkCount;
    }
}
