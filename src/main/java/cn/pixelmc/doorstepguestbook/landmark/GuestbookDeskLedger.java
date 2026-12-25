package cn.pixelmc.doorstepguestbook.landmark;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * World-scoped persistent ledger of guestbook desk instances. Enables remote photo confirmation
 * even when the player has traveled far away or the origin chunk has unloaded, while strictly
 * invalidating broken, moved, or replaced desks.
 */
public final class GuestbookDeskLedger extends SavedData {
    public static final String DATA_NAME = "doorstepguestbook_desk_ledger";

    private final LedgerCore core;

    public GuestbookDeskLedger() {
        this(new LedgerCore());
    }

    private GuestbookDeskLedger(LedgerCore core) {
        this.core = core;
    }

    public LedgerCore core() {
        return core;
    }

    public static GuestbookDeskLedger get(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld
                .getDataStorage()
                .computeIfAbsent(GuestbookDeskLedger::load, GuestbookDeskLedger::new, DATA_NAME);
    }

    public static GuestbookDeskLedger load(CompoundTag tag) {
        return new GuestbookDeskLedger(LedgerCore.fromTag(tag));
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        return core.toTag(tag);
    }

    public record DeskLocation(String dimension, long posLong) {}

    public record DeskRecord(
            UUID deskId,
            String dimension,
            long posLong,
            UUID ownerUuid,
            long revision,
            boolean active,
            String boundPhotoSha256,
            String boundPhotoMime,
            long photoUpdatedAtMs,
            long updatedAtMs) {}

    public record UpsertOutcome(
            DeskRecord record,
            boolean deskIdReassigned,
            UUID replacedDeskId,
            boolean ownerChanged) {}

    /** Pure-Java ledger core, testable without a running Minecraft server. */
    public static final class LedgerCore {
        private static final String TAG_DESKS = "Desks";
        private final Map<UUID, DeskRecord> byId = new HashMap<>();
        private final Map<DeskLocation, UUID> activeByLocation = new HashMap<>();
        private Runnable dirtyCallback = () -> {};

        public void setDirtyCallback(Runnable callback) {
            this.dirtyCallback = callback == null ? () -> {} : callback;
        }

        private void markDirty() {
            dirtyCallback.run();
        }

        /**
         * Registers or refreshes an active desk at {@code (dimension, posLong)}.
         *
         * <ul>
         *   <li>If {@code candidateDeskId} already belongs to a different active location (e.g.
         *       carried/cloned NBT), a fresh deskId is issued so two desks never share identity.
         *   <li>If another active desk previously occupied the same location, that prior desk is
         *       immediately invalidated so old tickets cannot bind to a replacement block.
         * </ul>
         */
        public synchronized UpsertOutcome registerOrUpdate(
                UUID candidateDeskId,
                String dimension,
                long posLong,
                UUID ownerUuid,
                long nowMs) {
            String dim = dimension == null ? "" : dimension;
            DeskLocation loc = new DeskLocation(dim, posLong);
            UUID deskId = candidateDeskId;
            boolean reassigned = false;

            if (deskId == null) {
                deskId = UUID.randomUUID();
                reassigned = true;
            } else {
                DeskRecord existingById = byId.get(deskId);
                if (existingById != null
                        && (!existingById.active()
                                || !existingById.dimension().equals(dim)
                                || existingById.posLong() != posLong
                                || (existingById.ownerUuid() != null
                                        && !existingById.ownerUuid().equals(ownerUuid)))) {
                    // A moved, retired or transferred desk cannot inherit private pictures or
                    // publishing rights.
                    deskId = UUID.randomUUID();
                    reassigned = true;
                }
            }

            UUID replacedId = null;
            UUID occupant = activeByLocation.get(loc);
            if (occupant != null && !occupant.equals(deskId)) {
                DeskRecord old = byId.get(occupant);
                if (old != null && old.active()) {
                    byId.put(
                            occupant,
                            new DeskRecord(
                                    old.deskId(),
                                    old.dimension(),
                                    old.posLong(),
                                    old.ownerUuid(),
                                    old.revision() + 1L,
                                    false,
                                    old.boundPhotoSha256(),
                                    old.boundPhotoMime(),
                                    old.photoUpdatedAtMs(),
                                    nowMs));
                    replacedId = occupant;
                }
            }

            DeskRecord current = byId.get(deskId);
            boolean ownerChanged = false;
            DeskRecord updated;
            if (current == null) {
                updated =
                        new DeskRecord(
                                deskId, dim, posLong, ownerUuid, 1L, true, "", "", 0L, nowMs);
            } else {
                ownerChanged = !Objects.equals(current.ownerUuid(), ownerUuid);
                long nextRev = ownerChanged ? current.revision() + 1L : current.revision();
                updated =
                        new DeskRecord(
                                deskId,
                                dim,
                                posLong,
                                ownerUuid,
                                nextRev,
                                true,
                                ownerChanged ? "" : current.boundPhotoSha256(),
                                ownerChanged ? "" : current.boundPhotoMime(),
                                ownerChanged ? 0L : current.photoUpdatedAtMs(),
                                nowMs);
            }

            byId.put(deskId, updated);
            activeByLocation.put(loc, deskId);
            markDirty();
            return new UpsertOutcome(updated, reassigned, replacedId, ownerChanged);
        }

        /** Marks a broken/removed desk inactive immediately. */
        public synchronized Optional<DeskRecord> markRemoved(
                UUID deskId, String dimension, long posLong, long nowMs) {
            DeskLocation loc = new DeskLocation(dimension == null ? "" : dimension, posLong);
            UUID targetId = deskId != null ? deskId : activeByLocation.get(loc);
            if (targetId == null) {
                return Optional.empty();
            }
            DeskRecord current = byId.get(targetId);
            if (current == null) {
                activeByLocation.remove(loc, targetId);
                return Optional.empty();
            }
            if (!current.dimension().equals(loc.dimension()) || current.posLong() != posLong)
                return Optional.empty();
            if (!current.active()) {
                activeByLocation.remove(loc, targetId);
                return Optional.of(current);
            }
            DeskRecord revoked =
                    new DeskRecord(
                            current.deskId(),
                            current.dimension(),
                            current.posLong(),
                            current.ownerUuid(),
                            current.revision() + 1L,
                            false,
                            current.boundPhotoSha256(),
                            current.boundPhotoMime(),
                            current.photoUpdatedAtMs(),
                            nowMs);
            byId.put(targetId, revoked);
            activeByLocation.remove(new DeskLocation(current.dimension(), current.posLong()), targetId);
            markDirty();
            return Optional.of(revoked);
        }

        public synchronized Optional<DeskRecord> find(UUID deskId) {
            return deskId == null ? Optional.empty() : Optional.ofNullable(byId.get(deskId));
        }

        public synchronized Optional<DeskRecord> findActiveAt(String dimension, long posLong) {
            UUID id = activeByLocation.get(new DeskLocation(dimension == null ? "" : dimension, posLong));
            if (id == null) {
                return Optional.empty();
            }
            DeskRecord record = byId.get(id);
            return record != null && record.active() ? Optional.of(record) : Optional.empty();
        }

        /**
         * Atomically binds a verified photo digest to the desk if instance identity, active state,
         * revision, and owner/admin authority all match. Does not trigger public landmark release.
         */
        public synchronized Optional<DeskRecord> bindPhoto(
                UUID deskId,
                long expectedRevision,
                UUID actorUuid,
                boolean isAdmin,
                String sha256,
                String mime,
                long nowMs) {
            DeskRecord current = byId.get(deskId);
            if (current == null || !current.active() || current.revision() != expectedRevision) {
                return Optional.empty();
            }
            if (!isAdmin && (current.ownerUuid() == null || !current.ownerUuid().equals(actorUuid))) {
                return Optional.empty();
            }
            DeskRecord updated =
                    new DeskRecord(
                            current.deskId(),
                            current.dimension(),
                            current.posLong(),
                            current.ownerUuid(),
                            current.revision(),
                            true,
                            sha256,
                            mime,
                            nowMs,
                            nowMs);
            byId.put(deskId, updated);
            markDirty();
            return Optional.of(updated);
        }

        /**
         * Reconciles a desk record against a currently loaded block entity without ever forcing an
         * unloaded chunk to load.
         */
        public synchronized boolean reconcileLoadedBlock(
                UUID deskId,
                String dimension,
                long posLong,
                boolean blockStillMatches,
                UUID liveOwnerUuid,
                long nowMs) {
            DeskRecord current = byId.get(deskId);
            if (current == null || !current.active()) {
                return false;
            }
            if (!blockStillMatches
                    || !current.dimension().equals(dimension)
                    || current.posLong() != posLong) {
                markRemoved(deskId, current.dimension(), current.posLong(), nowMs);
                return false;
            }
            if (!Objects.equals(current.ownerUuid(), liveOwnerUuid)) {
                // The next load will mint a fresh desk identity for the new owner.
                markRemoved(deskId, current.dimension(), current.posLong(), nowMs);
                return false;
            }
            return true;
        }

        public synchronized List<DeskRecord> snapshotAll() {
            return new ArrayList<>(byId.values());
        }

        public synchronized CompoundTag toTag(CompoundTag root) {
            ListTag list = new ListTag();
            for (DeskRecord record : byId.values()) {
                CompoundTag row = new CompoundTag();
                row.putUUID("DeskId", record.deskId());
                row.putString("Dimension", record.dimension());
                row.putLong("Pos", record.posLong());
                if (record.ownerUuid() != null) {
                    row.putUUID("OwnerUuid", record.ownerUuid());
                }
                row.putLong("Revision", record.revision());
                row.putBoolean("Active", record.active());
                row.putString("PhotoSha256", record.boundPhotoSha256());
                row.putString("PhotoMime", record.boundPhotoMime());
                row.putLong("PhotoUpdatedAt", record.photoUpdatedAtMs());
                row.putLong("UpdatedAt", record.updatedAtMs());
                list.add(row);
            }
            root.put(TAG_DESKS, list);
            return root;
        }

        public static LedgerCore fromTag(CompoundTag root) {
            LedgerCore core = new LedgerCore();
            if (root == null) {
                return core;
            }
            ListTag list = root.getList(TAG_DESKS, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag row = list.getCompound(i);
                if (!row.hasUUID("DeskId")) {
                    continue;
                }
                UUID deskId = row.getUUID("DeskId");
                String dim = row.getString("Dimension");
                long pos = row.getLong("Pos");
                UUID owner = row.hasUUID("OwnerUuid") ? row.getUUID("OwnerUuid") : null;
                long rev = Math.max(1L, row.getLong("Revision"));
                boolean active = row.getBoolean("Active");
                String sha = row.getString("PhotoSha256");
                String mime = row.getString("PhotoMime");
                long photoAt = row.getLong("PhotoUpdatedAt");
                long updatedAt = row.getLong("UpdatedAt");
                DeskRecord record =
                        new DeskRecord(deskId, dim, pos, owner, rev, active, sha, mime, photoAt, updatedAt);
                core.byId.put(deskId, record);
                if (active) {
                    core.activeByLocation.put(new DeskLocation(dim, pos), deskId);
                }
            }
            return core;
        }
    }
}
