package cn.pixelmc.doorstepguestbook.landmark;

import cn.pixelmc.doorstepguestbook.landmark.GuestbookDeskLedger.DeskRecord;

import java.util.Optional;
import java.util.UUID;

/**
 * Authorization-gated photo access contract for N6b/Hub/Manager integration.
 *
 * <p>Unpublished desk photos remain private to the desk owner/admin and are NEVER enumerable via a
 * bare SHA-256 public cache. Published and archived landmark photos require explicit server-side
 * Manager authorization and are fetched on demand by hash (never broadcast inside full snapshots).
 */
public interface LandmarkPhotoAccess {
    record PhotoBlob(String sha256, String mime, byte[] bytes) {}

    /** Returns the bound photo metadata for a desk (hash only, never raw bytes). */
    Optional<DeskRecord> findDesk(UUID deskId);

    /**
     * Reads a desk's bound photo strictly for its owner or an operator (works even before public
     * landmark publication). Rejects mismatched hashes to prevent cross-desk oracle probing.
     */
    Optional<PhotoBlob> readPhotoForOwner(
            UUID deskId, UUID actorUuid, boolean isAdmin, String expectedSha256);

    /**
     * Reads a photo only after the caller verifies that {@code deskId} has an actively published
     * landmark whose published hash equals {@code expectedSha256}.
     */
    Optional<PhotoBlob> readPhotoForPublishedLandmark(UUID deskId, String expectedSha256);

    /**
     * Reads a historical archived landmark photo strictly after Manager {@code authorizePhoto}
     * confirms the archived landmark is public and binds {@code expectedSha256}.
     */
    Optional<PhotoBlob> readPhotoForArchivedLandmark(String expectedSha256);
}
