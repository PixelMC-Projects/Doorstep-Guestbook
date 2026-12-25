package cn.pixelmc.doorstepguestbook.model;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Complete guestbook state serialized inside BlockEntity and dropped ItemStack NBT. */
public final class GuestbookData {
    public static final String ROOT_TAG = "GuestbookData";

    private static final String TAG_OWNER_UUID = "OwnerUuid";
    private static final String TAG_OWNER_NAME = "OwnerName";
    private static final String TAG_TITLE = "Title";
    private static final String TAG_WELCOME = "Welcome";
    private static final String TAG_ACCEPTING = "AcceptingMessages";
    private static final String TAG_TOTAL_VISITS = "TotalVisits";
    private static final String TAG_UNREAD_COUNT = "UnreadCount";
    private static final String TAG_ENTRIES = "Entries";
    private static final String TAG_DESK_ID = "DeskId";

    private UUID deskId;
    private UUID ownerUuid;
    private String ownerName = "";
    private String title = "";
    private String welcomeMessage = "";
    private boolean acceptingMessages = true;
    private int totalVisits;
    private int unreadCount;
    private final List<GuestbookEntry> entries = new ArrayList<>();

    public UUID getDeskId() {
        return deskId;
    }

    public void setDeskId(UUID deskId) {
        this.deskId = deskId;
    }

    public UUID getOwnerUuid() {
        return ownerUuid;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public void setOwner(UUID ownerUuid, String ownerName) {
        this.ownerUuid = ownerUuid;
        this.ownerName = ownerName == null ? "" : ownerName;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String rawTitle) {
        this.title =
                GuestbookRules.sanitizeSingleLine(
                        rawTitle, GuestbookRules.DEFAULT_MAX_TITLE_LENGTH);
    }

    public String getWelcomeMessage() {
        return welcomeMessage;
    }

    public void setWelcomeMessage(String rawWelcome, int maxLen) {
        this.welcomeMessage = GuestbookRules.sanitizeMultiLine(rawWelcome, maxLen, 5);
    }

    public boolean isAcceptingMessages() {
        return acceptingMessages;
    }

    public void setAcceptingMessages(boolean acceptingMessages) {
        this.acceptingMessages = acceptingMessages;
    }

    public int getTotalVisits() {
        return totalVisits;
    }

    public int getUnreadCount() {
        return unreadCount;
    }

    public void markAllRead() {
        this.unreadCount = 0;
    }

    public int getUniqueVisitorCount() {
        Set<UUID> visitors = new HashSet<>();
        for (GuestbookEntry entry : entries) {
            visitors.add(entry.getAuthorUuid());
        }
        return visitors.size();
    }

    public List<GuestbookEntry> getEntries() {
        return Collections.unmodifiableList(entries);
    }

    /** Returns entries sorted with pinned notes first, then newest-first. */
    public List<GuestbookEntry> getSortedEntries() {
        List<GuestbookEntry> sorted = new ArrayList<>(entries);
        sorted.sort(
                Comparator.comparing(GuestbookEntry::isPinned)
                        .reversed()
                        .thenComparing(
                                Comparator.comparingLong(GuestbookEntry::getCreatedAtEpochMs)
                                        .reversed()));
        return sorted;
    }

    public Optional<GuestbookEntry> findEntry(UUID entryId) {
        if (entryId == null) {
            return Optional.empty();
        }
        for (GuestbookEntry entry : entries) {
            if (entry.getId().equals(entryId)) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    /**
     * Appends a validated guestbook entry. When capacity is full, trims the oldest non-pinned entry
     * first; returns empty if the sanitized message is empty or all entries are pinned at capacity.
     */
    public Optional<GuestbookEntry> addEntry(
            UUID authorUuid,
            String authorName,
            String rawMessage,
            GuestbookStamp stamp,
            long nowEpochMs,
            int maxMessageLen,
            int maxEntries) {
        String cleanMessage = GuestbookRules.sanitizeMultiLine(rawMessage, maxMessageLen, 4);
        if (cleanMessage.isEmpty()) {
            return Optional.empty();
        }
        int limit = Math.max(1, maxEntries);
        while (entries.size() >= limit) {
            int evictIdx = findOldestUnpinnedIndex();
            if (evictIdx < 0) {
                return Optional.empty();
            }
            entries.remove(evictIdx);
        }
        String cleanAuthor = GuestbookRules.sanitizeSingleLine(authorName, 32);
        GuestbookEntry created =
                new GuestbookEntry(
                        UUID.randomUUID(),
                        authorUuid,
                        cleanAuthor.isEmpty() ? "Visitor" : cleanAuthor,
                        cleanMessage,
                        stamp,
                        nowEpochMs,
                        false,
                        false,
                        0L);
        entries.add(created);
        totalVisits++;
        if (ownerUuid == null || !ownerUuid.equals(authorUuid)) {
            unreadCount = Math.min(999, unreadCount + 1);
        }
        return Optional.of(created);
    }

    private int findOldestUnpinnedIndex() {
        int oldestIdx = -1;
        long oldestTs = Long.MAX_VALUE;
        for (int i = 0; i < entries.size(); i++) {
            GuestbookEntry entry = entries.get(i);
            if (!entry.isPinned() && entry.getCreatedAtEpochMs() < oldestTs) {
                oldestTs = entry.getCreatedAtEpochMs();
                oldestIdx = i;
            }
        }
        return oldestIdx;
    }

    public boolean togglePin(UUID entryId) {
        Optional<GuestbookEntry> found = findEntry(entryId);
        if (found.isEmpty()) {
            return false;
        }
        GuestbookEntry entry = found.get();
        entry.setPinned(!entry.isPinned());
        return true;
    }

    public boolean toggleThank(UUID entryId, long nowEpochMs) {
        Optional<GuestbookEntry> found = findEntry(entryId);
        if (found.isEmpty()) {
            return false;
        }
        GuestbookEntry entry = found.get();
        entry.setThanked(!entry.isThanked(), nowEpochMs);
        return true;
    }

    public boolean deleteEntry(UUID entryId) {
        if (entryId == null) {
            return false;
        }
        return entries.removeIf(entry -> entry.getId().equals(entryId));
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        if (deskId != null) {
            tag.putUUID(TAG_DESK_ID, deskId);
        }
        if (ownerUuid != null) {
            tag.putUUID(TAG_OWNER_UUID, ownerUuid);
        }
        tag.putString(TAG_OWNER_NAME, ownerName);
        tag.putString(TAG_TITLE, title);
        tag.putString(TAG_WELCOME, welcomeMessage);
        tag.putBoolean(TAG_ACCEPTING, acceptingMessages);
        tag.putInt(TAG_TOTAL_VISITS, totalVisits);
        tag.putInt(TAG_UNREAD_COUNT, unreadCount);
        ListTag list = new ListTag();
        for (GuestbookEntry entry : entries) {
            list.add(entry.toTag());
        }
        tag.put(TAG_ENTRIES, list);
        return tag;
    }

    public static GuestbookData fromTag(CompoundTag tag) {
        GuestbookData data = new GuestbookData();
        if (tag == null) {
            return data;
        }
        if (tag.hasUUID(TAG_DESK_ID)) {
            data.deskId = tag.getUUID(TAG_DESK_ID);
        }
        if (tag.hasUUID(TAG_OWNER_UUID)) {
            data.ownerUuid = tag.getUUID(TAG_OWNER_UUID);
        }
        data.ownerName = tag.getString(TAG_OWNER_NAME);
        data.title = tag.getString(TAG_TITLE);
        data.welcomeMessage = tag.getString(TAG_WELCOME);
        data.acceptingMessages = !tag.contains(TAG_ACCEPTING) || tag.getBoolean(TAG_ACCEPTING);
        data.totalVisits = Math.max(0, tag.getInt(TAG_TOTAL_VISITS));
        data.unreadCount = Math.max(0, tag.getInt(TAG_UNREAD_COUNT));
        ListTag list = tag.getList(TAG_ENTRIES, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            data.entries.add(GuestbookEntry.fromTag(list.getCompound(i)));
        }
        return data;
    }

    public GuestbookData copy() {
        return fromTag(toTag());
    }
}
