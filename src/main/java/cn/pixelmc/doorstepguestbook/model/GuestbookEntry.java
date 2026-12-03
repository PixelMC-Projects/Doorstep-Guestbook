package cn.pixelmc.doorstepguestbook.model;

import net.minecraft.nbt.CompoundTag;

import java.util.UUID;

public final class GuestbookEntry {
    private static final String TAG_ID = "Id";
    private static final String TAG_AUTHOR_UUID = "AuthorUuid";
    private static final String TAG_AUTHOR_NAME = "AuthorName";
    private static final String TAG_MESSAGE = "Message";
    private static final String TAG_STAMP = "Stamp";
    private static final String TAG_CREATED_AT = "CreatedAt";
    private static final String TAG_PINNED = "Pinned";
    private static final String TAG_THANKED = "Thanked";
    private static final String TAG_THANKED_AT = "ThankedAt";

    private final UUID id;
    private final UUID authorUuid;
    private final String authorName;
    private final String message;
    private final GuestbookStamp stamp;
    private final long createdAtEpochMs;
    private boolean pinned;
    private boolean thanked;
    private long thankedAtEpochMs;

    public GuestbookEntry(
            UUID id,
            UUID authorUuid,
            String authorName,
            String message,
            GuestbookStamp stamp,
            long createdAtEpochMs,
            boolean pinned,
            boolean thanked,
            long thankedAtEpochMs) {
        this.id = id;
        this.authorUuid = authorUuid;
        this.authorName = authorName;
        this.message = message;
        this.stamp = stamp == null ? GuestbookStamp.NONE : stamp;
        this.createdAtEpochMs = createdAtEpochMs;
        this.pinned = pinned;
        this.thanked = thanked;
        this.thankedAtEpochMs = thankedAtEpochMs;
    }

    public UUID getId() {
        return id;
    }

    public UUID getAuthorUuid() {
        return authorUuid;
    }

    public String getAuthorName() {
        return authorName;
    }

    public String getMessage() {
        return message;
    }

    public GuestbookStamp getStamp() {
        return stamp;
    }

    public long getCreatedAtEpochMs() {
        return createdAtEpochMs;
    }

    public boolean isPinned() {
        return pinned;
    }

    public void setPinned(boolean pinned) {
        this.pinned = pinned;
    }

    public boolean isThanked() {
        return thanked;
    }

    public void setThanked(boolean thanked, long epochMs) {
        this.thanked = thanked;
        this.thankedAtEpochMs = thanked ? epochMs : 0L;
    }

    public long getThankedAtEpochMs() {
        return thankedAtEpochMs;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID(TAG_ID, id);
        tag.putUUID(TAG_AUTHOR_UUID, authorUuid);
        tag.putString(TAG_AUTHOR_NAME, authorName);
        tag.putString(TAG_MESSAGE, message);
        tag.putString(TAG_STAMP, stamp.getId());
        tag.putLong(TAG_CREATED_AT, createdAtEpochMs);
        tag.putBoolean(TAG_PINNED, pinned);
        tag.putBoolean(TAG_THANKED, thanked);
        if (thanked && thankedAtEpochMs > 0L) {
            tag.putLong(TAG_THANKED_AT, thankedAtEpochMs);
        }
        return tag;
    }

    public static GuestbookEntry fromTag(CompoundTag tag) {
        UUID id = tag.hasUUID(TAG_ID) ? tag.getUUID(TAG_ID) : UUID.randomUUID();
        UUID authorUuid =
                tag.hasUUID(TAG_AUTHOR_UUID) ? tag.getUUID(TAG_AUTHOR_UUID) : new UUID(0L, 0L);
        String authorName = tag.getString(TAG_AUTHOR_NAME);
        String message = tag.getString(TAG_MESSAGE);
        GuestbookStamp stamp = GuestbookStamp.byId(tag.getString(TAG_STAMP));
        long createdAt = tag.getLong(TAG_CREATED_AT);
        boolean pinned = tag.getBoolean(TAG_PINNED);
        boolean thanked = tag.getBoolean(TAG_THANKED);
        long thankedAt = tag.getLong(TAG_THANKED_AT);
        return new GuestbookEntry(
                id, authorUuid, authorName, message, stamp, createdAt, pinned, thanked, thankedAt);
    }
}
