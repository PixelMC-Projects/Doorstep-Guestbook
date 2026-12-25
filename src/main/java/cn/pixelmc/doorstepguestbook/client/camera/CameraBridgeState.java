package cn.pixelmc.doorstepguestbook.client.camera;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

/**
 * Pure offline-testable state machine for {@link LandmarkCameraClientBridge}.
 *
 * <p>Owns connection-scoped ticket waiting (FIFO queue with immediate screen-interruption unlock
 * and stale-response tombstones so delayed replies never cancel a newer request or swallow an open
 * screen) and upload lifecycle tracking (distinguishing pre-commit cancellation from post-commit
 * detachment so exiting during an in-flight commit never falsely reports withdrawal).
 */
public final class CameraBridgeState {
    public static final long DEADLINE_NS = 15_000_000_000L;
    public static final long TOMBSTONE_TTL_NS = 45_000_000_000L;

    public enum TicketAction {
        ENTER_CAMERA,
        SHOW_ERROR,
        CANCEL_STALE_TICKET,
        IGNORE
    }

    public record TicketResolution(TicketAction action, UUID cancelTicketId, String errorCode) {
        public static TicketResolution enter() {
            return new TicketResolution(TicketAction.ENTER_CAMERA, null, "");
        }

        public static TicketResolution showError(String errorCode) {
            return new TicketResolution(
                    TicketAction.SHOW_ERROR, null, errorCode == null ? "" : errorCode);
        }

        public static TicketResolution cancelStale(UUID ticketId) {
            return new TicketResolution(TicketAction.CANCEL_STALE_TICKET, ticketId, "");
        }

        public static TicketResolution ignore() {
            return new TicketResolution(TicketAction.IGNORE, null, "");
        }
    }

    public enum CancelDecision {
        /** Upload had not sent commit yet; caller should send cancel packet and notify canceled. */
        CANCEL_BEFORE_COMMIT,
        /** Commit packet was already sent; caller must close UI without claiming withdrawal. */
        DETACH_PENDING_COMMIT,
        /** No active upload matched this ticket; caller may cancel the unused ticket directly. */
        CANCEL_TICKET_ONLY
    }

    public record ExpireOutcome(boolean ticketTimedOut, UploadSlot timedOutUpload) {}

    private static final class PendingTicket {
        final UUID deskId;
        final long requestedAtNs;
        boolean active;

        PendingTicket(UUID deskId, long requestedAtNs) {
            this.deskId = deskId;
            this.requestedAtNs = requestedAtNs;
            this.active = true;
        }
    }

    public static final class UploadSlot {
        public final UUID ticketId;
        public final UUID deskId;
        public final String sha256;
        public final String mime;
        public final byte[] bytes;
        public final int chunkSize;
        public final int chunkCount;
        public final long connectionEpoch;
        public long progressAtNs;
        public boolean commitSent;
        public boolean detached;
        public LandmarkCameraClientBridge.UploadListener listener;

        UploadSlot(
                UUID ticketId,
                UUID deskId,
                String sha256,
                String mime,
                byte[] bytes,
                int chunkSize,
                long connectionEpoch,
                long nowNs,
                LandmarkCameraClientBridge.UploadListener listener) {
            this.ticketId = ticketId;
            this.deskId = deskId;
            this.sha256 = sha256;
            this.mime = mime;
            this.bytes = bytes;
            this.chunkSize = chunkSize;
            this.chunkCount = (bytes.length + chunkSize - 1) / chunkSize;
            this.connectionEpoch = connectionEpoch;
            this.progressAtNs = nowNs;
            this.listener = listener;
        }
    }

    private long connectionEpoch = 1L;
    private final Deque<PendingTicket> pendingTickets = new ArrayDeque<>();
    private UploadSlot activeUpload;

    public long connectionEpoch() {
        return connectionEpoch;
    }

    public void reset() {
        connectionEpoch++;
        pendingTickets.clear();
        activeUpload = null;
    }

    public boolean hasActiveTicketRequest(long nowNs) {
        pruneOldTombstones(nowNs);
        for (PendingTicket p : pendingTickets) {
            if (p.active && nowNs - p.requestedAtNs < DEADLINE_NS) {
                return true;
            }
        }
        return false;
    }

    public boolean beginTicketRequest(UUID deskId, long nowNs) {
        if (deskId == null) {
            return false;
        }
        pruneOldTombstones(nowNs);
        for (PendingTicket p : pendingTickets) {
            if (p.active) {
                if (nowNs - p.requestedAtNs < DEADLINE_NS) {
                    return false;
                }
                p.active = false;
            }
        }
        pendingTickets.addLast(new PendingTicket(deskId, nowNs));
        return true;
    }

    /**
     * Immediately unlocks waiting when another screen opens during the ticket RTT, leaving a FIFO
     * tombstone so the late server response is drained without clearing any subsequent request.
     */
    public boolean interruptWaitingForScreen(long nowNs) {
        pruneOldTombstones(nowNs);
        boolean interrupted = false;
        for (PendingTicket p : pendingTickets) {
            if (p.active) {
                p.active = false;
                interrupted = true;
            }
        }
        return interrupted;
    }

    public TicketResolution onTicketResponse(
            boolean ok,
            UUID ticketId,
            UUID responseDeskId,
            String errorCode,
            boolean hasOpenScreen,
            long nowNs) {
        pruneOldTombstones(nowNs);
        PendingTicket head = pendingTickets.peekFirst();
        if (head == null) {
            return ok && ticketId != null
                    ? TicketResolution.cancelStale(ticketId)
                    : TicketResolution.ignore();
        }
        if (!head.active) {
            pendingTickets.pollFirst();
            return ok && ticketId != null
                    ? TicketResolution.cancelStale(ticketId)
                    : TicketResolution.ignore();
        }
        if (ok && (responseDeskId == null || !head.deskId.equals(responseDeskId))) {
            // Stray delayed ticket from a different desk must not clear the current active wait.
            return ticketId != null
                    ? TicketResolution.cancelStale(ticketId)
                    : TicketResolution.ignore();
        }
        pendingTickets.pollFirst();
        if (!ok) {
            return TicketResolution.showError(errorCode);
        }
        if (hasOpenScreen) {
            return ticketId != null
                    ? TicketResolution.cancelStale(ticketId)
                    : TicketResolution.ignore();
        }
        return TicketResolution.enter();
    }

    public ExpireOutcome expire(long nowNs) {
        boolean ticketTimedOut = false;
        for (PendingTicket p : pendingTickets) {
            if (p.active && nowNs - p.requestedAtNs >= DEADLINE_NS) {
                p.active = false;
                ticketTimedOut = true;
            }
        }
        pruneOldTombstones(nowNs);
        UploadSlot timedOutUpload = null;
        if (activeUpload != null && nowNs - activeUpload.progressAtNs >= DEADLINE_NS) {
            timedOutUpload = activeUpload;
            activeUpload = null;
        }
        return new ExpireOutcome(ticketTimedOut, timedOutUpload);
    }

    private void pruneOldTombstones(long nowNs) {
        while (!pendingTickets.isEmpty()) {
            PendingTicket head = pendingTickets.peekFirst();
            if (!head.active && nowNs - head.requestedAtNs >= TOMBSTONE_TTL_NS) {
                pendingTickets.pollFirst();
            } else {
                break;
            }
        }
    }

    public UploadSlot startUpload(
            UUID ticketId,
            UUID deskId,
            String sha256,
            String mime,
            byte[] bytes,
            int chunkSize,
            long expectedEpoch,
            long nowNs,
            LandmarkCameraClientBridge.UploadListener listener) {
        if (expectedEpoch != connectionEpoch || ticketId == null || deskId == null) {
            return null;
        }
        UploadSlot slot =
                new UploadSlot(
                        ticketId,
                        deskId,
                        sha256,
                        mime,
                        bytes,
                        chunkSize,
                        connectionEpoch,
                        nowNs,
                        listener);
        activeUpload = slot;
        return slot;
    }

    public UploadSlot activeUpload() {
        return activeUpload;
    }

    public UploadSlot activeUploadFor(UUID ticketId) {
        if (activeUpload == null || ticketId == null || !activeUpload.ticketId.equals(ticketId)) {
            return null;
        }
        return activeUpload;
    }

    public boolean hasPendingCommit(UUID ticketId) {
        UploadSlot slot = activeUploadFor(ticketId);
        return slot != null && slot.commitSent;
    }

    public void markCommitSent(UploadSlot slot) {
        if (slot != null && activeUpload == slot) {
            slot.commitSent = true;
        }
    }

    public void clearUpload(UploadSlot slot) {
        if (slot != null && activeUpload == slot) {
            activeUpload = null;
        }
    }

    public void clearUploadForTicket(UUID ticketId) {
        if (activeUpload != null && activeUpload.ticketId.equals(ticketId)) {
            activeUpload = null;
        }
    }

    /**
     * Handles user Esc/close during an active upload: cancels before commit is sent, or detaches
     * cleanly once commit is already in flight so a committed upload is never falsely reported as
     * withdrawn.
     */
    public CancelDecision cancelOrDetachUpload(UUID ticketId) {
        UploadSlot slot = activeUploadFor(ticketId);
        if (slot == null) {
            return CancelDecision.CANCEL_TICKET_ONLY;
        }
        if (slot.commitSent) {
            slot.detached = true;
            slot.listener = null;
            return CancelDecision.DETACH_PENDING_COMMIT;
        }
        activeUpload = null;
        slot.listener = null;
        return CancelDecision.CANCEL_BEFORE_COMMIT;
    }

    public boolean detachUploadIfPendingCommit(UUID ticketId) {
        UploadSlot slot = activeUploadFor(ticketId);
        if (slot != null && slot.commitSent) {
            slot.detached = true;
            slot.listener = null;
            return true;
        }
        return false;
    }

    /**
     * Authoritative classification of server/client error codes where the current ticket cannot be
     * retried or reused for in-place retake.
     */
    public static boolean isTerminalTicketError(String errorCode) {
        if (errorCode == null || errorCode.isBlank()) {
            return false;
        }
        return switch (errorCode) {
            case "FEATURE_DISABLED",
                            "CAPABILITY_NOT_NEGOTIATED",
                            "TICKET_NOT_FOUND",
                            "SERVER_CHANGED",
                            "TICKET_PLAYER_MISMATCH",
                            "SESSION_CHANGED",
                            "TICKET_ALREADY_USED",
                            "TICKET_REVOKED",
                            "TICKET_EXPIRED",
                            "DESK_NOT_FOUND",
                            "DESK_REMOVED",
                            "DESK_MODIFIED",
                            "DESK_MISMATCH",
                            "DESK_CHANGED_OR_REVOKED",
                            "NO_PERMISSION",
                            "TOO_FAR_FROM_DESK",
                            "DISCONNECTED" ->
                    true;
            default -> false;
        };
    }
}
