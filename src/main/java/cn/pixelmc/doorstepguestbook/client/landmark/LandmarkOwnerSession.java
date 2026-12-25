package cn.pixelmc.doorstepguestbook.client.landmark;

import cn.pixelmc.doorstepguestbook.landmark.LandmarkNetwork;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSpec;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Client-side state &amp; draft store for the guestbook owner's Landmark bookmark tab.
 *
 * <p>Preserves unsaved drafts across remote camera trips (including failed or cancelled shots),
 * updates the origin desk's bound photo digest when an upload commits from afar, and clears all
 * state on server switch/disconnect.
 */
public final class LandmarkOwnerSession {
    public static final List<String> STAMPS =
            List.of("snow", "cherry", "coast", "wheat", "moss", "star");

    public record DeskLandmarkState(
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
            boolean feedbackError) {}

    public static final class Draft {
        public String title = "";
        public String message = "";
        public String sign = "";
        public String stamp = "snow";
        public boolean includePhoto = true;
        public String photoSha256 = "";
        public boolean dirty = false;
    }

    private static final Map<BlockPos, DeskLandmarkState> STATES = new HashMap<>();
    private static final Map<UUID, Draft> DRAFTS =
            new java.util.LinkedHashMap<>(32, .75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<UUID, Draft> eldest) {
                    return size() > 64;
                }
            };
    private static final Map<UUID, BlockPos> DESK_TO_POS = new HashMap<>();
    private static final Map<UUID, Boolean> PHOTO_PUBLISHED = new HashMap<>();

    private LandmarkOwnerSession() {}

    public static synchronized void clearAll() {
        STATES.clear();
        DRAFTS.clear();
        DESK_TO_POS.clear();
        PHOTO_PUBLISHED.clear();
    }

    /** A position alone does not identify a desk across dimensions or replacement blocks. */
    public static synchronized void beginDesk(BlockPos pos, UUID currentId) {
        DeskLandmarkState prev = STATES.get(pos);
        if (prev != null && !java.util.Objects.equals(prev.deskId(), currentId)) {
            STATES.remove(pos);
            if (prev.deskId() != null) {
                DESK_TO_POS.remove(prev.deskId());
                PHOTO_PUBLISHED.remove(prev.deskId());
            }
        }
    }

    public static synchronized void onServerState(LandmarkNetwork.S2CLandmarkDeskStatePacket pkt) {
        if (pkt == null || pkt.pos() == null) {
            return;
        }
        BlockPos pos = pkt.pos().immutable();
        beginDesk(pos, pkt.deskId());
        DeskLandmarkState prev = STATES.get(pos);
        if (prev != null && pkt.feedbackError() && pkt.landmarkAvailable()) return;
        String oldSha = prev != null ? prev.photoSha256() : "";
        String newSha = LandmarkPhotoSpec.normalizeSha256(pkt.photoSha256());

        // If previously registered landmark was withdrawn or photo cleared, evict stale cached
        // hash!
        if (prev != null && prev.registered() && !pkt.registered() && !oldSha.isEmpty()) {
            LandmarkClientPhotos.invalidateCached(oldSha);
        } else if (!oldSha.isEmpty() && !oldSha.equals(newSha)) {
            LandmarkClientPhotos.invalidateCached(oldSha);
        }

        DeskLandmarkState next =
                new DeskLandmarkState(
                        pos,
                        pkt.landmarkAvailable(),
                        pkt.deskId(),
                        pkt.registered(),
                        pkt.landmarkId(),
                        pkt.title(),
                        pkt.message(),
                        pkt.sign(),
                        STAMPS.contains(pkt.stamp()) ? pkt.stamp() : "snow",
                        newSha,
                        pkt.usedCount(),
                        Math.max(1, pkt.maxLimit()),
                        pkt.readOnly(),
                        pkt.feedbackMessage(),
                        pkt.feedbackError());
        STATES.put(pos, next);
        if (pkt.deskId() != null) {
            DESK_TO_POS.put(pkt.deskId(), pos);
            PHOTO_PUBLISHED.put(pkt.deskId(), pkt.registered() && pkt.photoPublished());
        }

        if (pkt.deskId() == null) return;
        Draft draft = DRAFTS.get(pkt.deskId());
        if (draft == null || !draft.dirty) {
            Draft synced = draft != null ? draft : new Draft();
            synced.title = next.title();
            synced.message = next.message();
            synced.sign = next.sign();
            synced.stamp = next.stamp();
            synced.photoSha256 = next.photoSha256();
            synced.includePhoto = pkt.photoPublished() && !next.photoSha256().isEmpty();
            synced.dirty = false;
            DRAFTS.put(pkt.deskId(), synced);
        } else {
            // Preserve user's unsaved text draft while syncing latest bound photo hash
            draft.photoSha256 = newSha;
            if (newSha.isEmpty() || !pkt.feedbackError() && !pkt.feedbackMessage().isBlank())
                draft.includePhoto = pkt.photoPublished() && !newSha.isEmpty();
        }
    }

    /**
     * Called when a remote camera upload commits for {@code deskId}, even if the player walked far
     * away.
     */
    public static synchronized void onPhotoCommitted(UUID deskId, String sha256, byte[] jpegBytes) {
        String norm = LandmarkPhotoSpec.normalizeSha256(sha256);
        if (deskId == null || norm.isEmpty()) {
            return;
        }
        if (jpegBytes != null && jpegBytes.length > 0) {
            LandmarkClientPhotos.rememberOwnerPreview(deskId, norm, jpegBytes);
        }
        Draft draft = DRAFTS.computeIfAbsent(deskId, ignored -> new Draft());
        draft.photoSha256 = norm;
        BlockPos pos = DESK_TO_POS.get(deskId);
        if (pos == null) return;
        DeskLandmarkState prev = STATES.get(pos);
        if (prev != null && deskId.equals(prev.deskId())) {
            // Keep a published text-only letter private until the owner opts in to sharing.
            if (!prev.registered()) {
                draft.includePhoto = true;
                draft.dirty = true;
            }
            STATES.put(
                    pos,
                    new DeskLandmarkState(
                            prev.pos(),
                            prev.landmarkAvailable(),
                            prev.deskId(),
                            prev.registered(),
                            prev.landmarkId(),
                            prev.title(),
                            prev.message(),
                            prev.sign(),
                            prev.stamp(),
                            norm,
                            prev.usedCount(),
                            prev.maxLimit(),
                            prev.readOnly(),
                            prev.feedbackMessage(),
                            prev.feedbackError()));
        }
    }

    /** Preserves the owner's form draft before launching remote camera or editing. */
    public static synchronized void saveDraft(
            BlockPos pos,
            UUID deskId,
            String title,
            String message,
            String sign,
            String stamp,
            boolean includePhoto,
            String photoSha256) {
        if (pos == null) {
            return;
        }
        if (deskId == null) return;
        BlockPos key = pos.immutable();
        if (STATES.get(key) != null && !deskId.equals(STATES.get(key).deskId())) return;
        if (deskId != null) {
            DESK_TO_POS.put(deskId, key);
        }
        Draft draft = DRAFTS.computeIfAbsent(deskId, ignored -> new Draft());
        boolean changed =
                !java.util.Objects.equals(title, draft.title)
                        || !java.util.Objects.equals(message, draft.message)
                        || !java.util.Objects.equals(sign, draft.sign)
                        || !java.util.Objects.equals(stamp, draft.stamp)
                        || includePhoto != draft.includePhoto;
        draft.title = title == null ? "" : title;
        draft.message = message == null ? "" : message;
        draft.sign = sign == null ? "" : sign;
        draft.stamp = STAMPS.contains(stamp) ? stamp : "snow";
        draft.includePhoto = includePhoto;
        draft.photoSha256 = LandmarkPhotoSpec.normalizeSha256(photoSha256);
        draft.dirty |= changed;
    }

    public static synchronized void markDraftClean(BlockPos pos) {
        if (pos == null) return;
        Draft d = draftFor(pos).orElse(null);
        if (d != null) {
            d.dirty = false;
        }
    }

    public static synchronized Optional<DeskLandmarkState> stateFor(BlockPos pos) {
        return pos == null ? Optional.empty() : Optional.ofNullable(STATES.get(pos.immutable()));
    }

    public static synchronized Optional<Draft> draftFor(BlockPos pos) {
        return stateFor(pos).map(DeskLandmarkState::deskId).map(DRAFTS::get);
    }

    /**
     * Returns {@code true} when {@code deskId} is already registered publicly as a text/stamp-only
     * landmark so remote retake feedback can tell the owner that the new shot stays a draft until
     * attachment is enabled and saved.
     */
    public static synchronized boolean isRegisteredTextOnly(UUID deskId) {
        if (deskId == null) {
            return false;
        }
        BlockPos pos = DESK_TO_POS.get(deskId);
        if (pos == null) {
            return false;
        }
        DeskLandmarkState st = STATES.get(pos);
        if (st == null || !st.registered() || !deskId.equals(st.deskId())) {
            return false;
        }
        return !Boolean.TRUE.equals(PHOTO_PUBLISHED.get(deskId));
    }

    public static synchronized boolean isRegistered(UUID deskId) {
        if (deskId == null) {
            return false;
        }
        BlockPos pos = DESK_TO_POS.get(deskId);
        if (pos == null) {
            return false;
        }
        DeskLandmarkState st = STATES.get(pos);
        return st != null && st.registered() && deskId.equals(st.deskId());
    }

    public static synchronized boolean isLandmarkTabVisible(BlockPos pos) {
        DeskLandmarkState st = pos == null ? null : STATES.get(pos.immutable());
        return st != null && st.landmarkAvailable();
    }

    public static String stampLabel(String stamp) {
        if (stamp == null) return "雪驿";
        return switch (stamp) {
            case "cherry" -> "樱桥";
            case "coast" -> "海灯";
            case "wheat" -> "麦田";
            case "moss" -> "萤林";
            case "star" -> "星轨";
            default -> "雪驿";
        };
    }

    public static int stampAccentColor(String stamp) {
        if (stamp == null) return 0xFF567996;
        return switch (stamp) {
            case "cherry" -> 0xFFB85B73;
            case "coast" -> 0xFF3E6F8E;
            case "wheat" -> 0xFFA47A36;
            case "moss" -> 0xFF4A7B56;
            case "star" -> 0xFF6A5894;
            default -> 0xFF567996;
        };
    }
}
