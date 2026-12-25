package cn.pixelmc.doorstepguestbook.landmark;

import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoAccess.PhotoBlob;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Server-side authorization-gated on-demand photo download planner &amp; rate limiter.
 *
 * <p>Strictly separates:
 *
 * <ul>
 *   <li>{@link #MODE_PUBLIC_LANDMARK}: requires authoritative Manager {@code authorizePhoto}
 *       approval (never trusts client plaintext parameters), supports both live active landmarks
 *       and historically archived public landmarks, and blocks removed live desks.
 *   <li>{@link #MODE_OWNER_DESK}: strictly checks {@link LandmarkPhotoAccess#readPhotoForOwner} for
 *       unpublished / private desk previews so visitors can never enumerate or fetch private
 *       photos.
 * </ul>
 */
public final class LandmarkPhotoDownloadService {
    public static final byte MODE_PUBLIC_LANDMARK = 0;
    public static final byte MODE_OWNER_DESK = 1;

    private static final long MIN_REQUEST_INTERVAL_MS = 120L;
    private static final int MAX_CONCURRENT_PER_PLAYER = 2;

    public record DownloadPlan(
            boolean ok,
            String sha256,
            String mime,
            int totalBytes,
            List<byte[]> chunks,
            String errorCode) {
        public static DownloadPlan denied(String errorCode) {
            return new DownloadPlan(false, "", "", 0, List.of(), errorCode);
        }

        public static DownloadPlan success(PhotoBlob blob, int chunkSize) {
            byte[] data = blob.bytes();
            int safeChunk = Math.max(4096, Math.min(LandmarkPhotoSpec.CHUNK_SIZE, chunkSize));
            int count = (data.length + safeChunk - 1) / safeChunk;
            List<byte[]> parts = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int start = i * safeChunk;
                int end = Math.min(data.length, start + safeChunk);
                parts.add(Arrays.copyOfRange(data, start, end));
            }
            return new DownloadPlan(true, blob.sha256(), blob.mime(), data.length, parts, "");
        }
    }

    private final Map<UUID, Long> lastRequestAt = new HashMap<>();
    private final Map<UUID, Integer> inflightCount = new HashMap<>();

    public synchronized boolean tryAcquireSlot(UUID playerUuid, long nowMs) {
        if (playerUuid == null) {
            return false;
        }
        int active = inflightCount.getOrDefault(playerUuid, 0);
        if (active >= MAX_CONCURRENT_PER_PLAYER) {
            return false;
        }
        Long prev = lastRequestAt.get(playerUuid);
        if (prev != null && nowMs - prev < MIN_REQUEST_INTERVAL_MS) {
            return false;
        }
        lastRequestAt.put(playerUuid, nowMs);
        inflightCount.put(playerUuid, active + 1);
        return true;
    }

    public synchronized void releaseSlot(UUID playerUuid) {
        if (playerUuid == null) {
            return;
        }
        int active = inflightCount.getOrDefault(playerUuid, 0);
        if (active <= 1) {
            inflightCount.remove(playerUuid);
        } else {
            inflightCount.put(playerUuid, active - 1);
        }
    }

    public synchronized void onPlayerDisconnect(UUID playerUuid) {
        if (playerUuid != null) {
            lastRequestAt.remove(playerUuid);
            inflightCount.remove(playerUuid);
        }
    }

    /**
     * Resolves an owner/admin private preview photo for a desk without exposing it to the public
     * photo pool.
     */
    public DownloadPlan planOwnerPreview(
            LandmarkPhotoAccess access,
            UUID deskId,
            UUID actorUuid,
            boolean isAdmin,
            String expectedSha256) {
        if (access == null || deskId == null || actorUuid == null) {
            return DownloadPlan.denied("DENIED");
        }
        String norm = LandmarkPhotoSpec.normalizeSha256(expectedSha256);
        if (norm.isEmpty()) {
            return DownloadPlan.denied("INVALID_SHA256");
        }
        Optional<PhotoBlob> blob = access.readPhotoForOwner(deskId, actorUuid, isAdmin, norm);
        if (blob.isEmpty()) {
            return DownloadPlan.denied("DENIED_OR_MISSING");
        }
        return DownloadPlan.success(blob.get(), LandmarkPhotoSpec.CHUNK_SIZE);
    }

    /**
     * Resolves a public or historically archived landmark photo ONLY after Manager {@code
     * authorizePhoto} returned {@code authorized == true}.
     */
    public DownloadPlan planAuthorizedPublicPhoto(
            LandmarkPhotoAccess access,
            LandmarkManagerBridge.PhotoAuthResult auth,
            String expectedSha256) {
        if (access == null || auth == null || !auth.authorized()) {
            return DownloadPlan.denied(
                    auth != null && !auth.reason().isEmpty() ? auth.reason() : "UNAUTHORIZED");
        }
        String norm = LandmarkPhotoSpec.normalizeSha256(expectedSha256);
        if (norm.isEmpty()) {
            return DownloadPlan.denied("INVALID_SHA256");
        }
        if ("archived".equals(auth.archiveStatus())) {
            // Historical archived volume: photo is authorized by Manager's frozen public record.
            Optional<PhotoBlob> archivedBlob = access.readPhotoForArchivedLandmark(norm);
            return archivedBlob
                    .map(blob -> DownloadPlan.success(blob, LandmarkPhotoSpec.CHUNK_SIZE))
                    .orElseGet(() -> DownloadPlan.denied("PHOTO_UNAVAILABLE"));
        }
        // Live active archive: also verify the desk is still active in the local ledger (not broken).
        UUID deskUuid;
        try {
            deskUuid = UUID.fromString(auth.deskId());
        } catch (IllegalArgumentException invalid) {
            return DownloadPlan.denied("INVALID_DESK");
        }
        Optional<PhotoBlob> liveBlob = access.readPhotoForPublishedLandmark(deskUuid, norm);
        return liveBlob.map(blob -> DownloadPlan.success(blob, LandmarkPhotoSpec.CHUNK_SIZE))
                .orElseGet(() -> DownloadPlan.denied("PHOTO_UNAVAILABLE"));
    }
}
