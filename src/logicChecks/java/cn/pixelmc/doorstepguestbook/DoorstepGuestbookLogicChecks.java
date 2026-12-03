package cn.pixelmc.doorstepguestbook;

import cn.pixelmc.doorstepguestbook.model.GuestbookData;
import cn.pixelmc.doorstepguestbook.model.GuestbookEntry;
import cn.pixelmc.doorstepguestbook.model.GuestbookRules;
import cn.pixelmc.doorstepguestbook.model.GuestbookStamp;
import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;

import net.minecraft.nbt.CompoundTag;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class DoorstepGuestbookLogicChecks {
    private DoorstepGuestbookLogicChecks() {}

    public static void main(String[] args) {
        checkSanitization();
        checkPermissionsAndCooldown();
        checkDataLifecycleAndPinEviction();
        checkNbtRoundTrip();
        checkWoodAndStyleIds();
        System.out.println("All Doorstep Guestbook logic checks passed.");
    }

    private static void checkSanitization() {
        assertEquals(
                "Hello World",
                GuestbookRules.sanitizeSingleLine("  Hello\u00A7a   World\n\t ", 32),
                "Single-line sanitization strips formatting codes and extra spaces");
        assertEquals(
                "Line1\nLine2",
                GuestbookRules.sanitizeMultiLine("Line1\r\nLine2\nLine3", 64, 2),
                "Multi-line sanitization respects max line cap");
        assertEquals(
                "abcde",
                GuestbookRules.sanitizeSingleLine("abcdefghij", 5),
                "Single-line sanitization enforces max length");
    }

    private static void checkPermissionsAndCooldown() {
        UUID owner = UUID.randomUUID();
        UUID visitor = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        assertTrue(GuestbookRules.isOwnerOrAdmin(owner, false, owner), "Owner recognized");
        assertTrue(GuestbookRules.isOwnerOrAdmin(stranger, true, owner), "Admin override");
        assertTrue(!GuestbookRules.isOwnerOrAdmin(visitor, false, owner), "Visitor is not owner");

        assertTrue(
                GuestbookRules.canDeleteEntry(visitor, false, owner, visitor, true),
                "Visitor can delete own entry when enabled");
        assertTrue(
                !GuestbookRules.canDeleteEntry(visitor, false, owner, visitor, false),
                "Visitor blocked from deleting own entry when disabled");
        assertTrue(
                !GuestbookRules.canDeleteEntry(stranger, false, owner, visitor, true),
                "Stranger cannot delete another visitor's entry");
        assertTrue(
                GuestbookRules.canDeleteEntry(owner, false, owner, visitor, false),
                "Owner can always delete entries");

        assertEquals(
                15000L,
                GuestbookRules.remainingCooldownMs(10000L, 25000L, 30),
                "Remaining cooldown calculated accurately");
        assertEquals(
                0L,
                GuestbookRules.remainingCooldownMs(10000L, 45000L, 30),
                "Expired cooldown returns zero");
    }

    private static void checkDataLifecycleAndPinEviction() {
        UUID owner = UUID.randomUUID();
        UUID guestA = UUID.randomUUID();
        UUID guestB = UUID.randomUUID();

        GuestbookData data = new GuestbookData();
        data.setOwner(owner, "zcpu");
        data.setTitle("  Cozy Cottage  ");
        data.setWelcomeMessage("Welcome! Leave a note.", 160);

        Optional<GuestbookEntry> e1 =
                data.addEntry(guestA, "Alex", "First note!", GuestbookStamp.HEART, 1000L, 140, 2);
        assertTrue(e1.isPresent(), "First entry added");
        assertEquals(1, data.getUnreadCount(), "Guest entry increments unread count");

        data.togglePin(e1.get().getId());
        Optional<GuestbookEntry> e2 =
                data.addEntry(guestB, "Steve", "Second note!", GuestbookStamp.HOUSE, 2000L, 140, 2);
        assertTrue(e2.isPresent(), "Second entry added");
        assertEquals(2, data.getUniqueVisitorCount(), "Two unique visitors tracked");

        // Adding a 3rd entry with capacity 2 must evict the unpinned e2, keeping pinned e1.
        Optional<GuestbookEntry> e3 =
                data.addEntry(owner, "zcpu", "Owner reply!", GuestbookStamp.STAR, 3000L, 140, 2);
        assertTrue(e3.isPresent(), "Third entry evicts oldest unpinned entry");
        assertEquals(2, data.getUnreadCount(), "Owner own entry does not increment unread count");

        List<GuestbookEntry> sorted = data.getSortedEntries();
        assertEquals(2, sorted.size(), "Capacity maintained at 2");
        assertEquals(e1.get().getId(), sorted.get(0).getId(), "Pinned entry stays first");
        assertEquals(e3.get().getId(), sorted.get(1).getId(), "Newest unpinned entry second");

        data.toggleThank(e1.get().getId(), 4000L);
        assertTrue(data.findEntry(e1.get().getId()).get().isThanked(), "Thank seal toggled on");

        data.markAllRead();
        assertEquals(0, data.getUnreadCount(), "Mark all read clears unread badge");
    }

    private static void checkNbtRoundTrip() {
        UUID owner = UUID.randomUUID();
        UUID guest = UUID.randomUUID();

        GuestbookData original = new GuestbookData();
        original.setOwner(owner, "zcpu");
        original.setTitle("Oak Doorstep");
        original.setWelcomeMessage("Tea is warm inside.", 160);
        original.setAcceptingMessages(false);
        GuestbookEntry added =
                original.addEntry(
                                guest,
                                "Visitor",
                                "Loved your garden!",
                                GuestbookStamp.LANTERN,
                                123456L,
                                140,
                                64)
                        .orElseThrow();
        original.togglePin(added.getId());
        original.toggleThank(added.getId(), 123999L);

        CompoundTag tag = original.toTag();
        GuestbookData restored = GuestbookData.fromTag(tag);

        assertEquals(owner, restored.getOwnerUuid(), "Owner UUID round-trips");
        assertEquals("Oak Doorstep", restored.getTitle(), "Title round-trips");
        assertEquals("Tea is warm inside.", restored.getWelcomeMessage(), "Welcome round-trips");
        assertTrue(!restored.isAcceptingMessages(), "Accepting flag round-trips");
        assertEquals(1, restored.getTotalVisits(), "Visit counter round-trips");
        assertEquals(1, restored.getEntries().size(), "Entries list round-trips");
        GuestbookEntry restoredEntry = restored.getEntries().get(0);
        assertEquals(GuestbookStamp.LANTERN, restoredEntry.getStamp(), "Stamp round-trips");
        assertTrue(restoredEntry.isPinned(), "Pinned flag round-trips");
        assertTrue(restoredEntry.isThanked(), "Thanked flag round-trips");
    }

    private static void checkWoodAndStyleIds() {
        assertEquals(
                "tabletop_guestbook_oak",
                GuestbookWood.OAK.blockPath(GuestbookStyle.TABLETOP),
                "Oak tabletop block path");
        assertEquals(
                "pedestal_guestbook_cherry",
                GuestbookWood.CHERRY.blockPath(GuestbookStyle.PEDESTAL),
                "Cherry pedestal block path");
        assertEquals(
                "wall_guestbook_bamboo",
                GuestbookWood.BAMBOO.blockPath(GuestbookStyle.WALL),
                "Bamboo wall block path");
        assertEquals(
                18, GuestbookStyle.values().length * GuestbookWood.values().length, "18 blocks");
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Assertion failed: " + message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(
                    "Assertion failed: "
                            + message
                            + " (expected="
                            + expected
                            + ", actual="
                            + actual
                            + ")");
        }
    }
}
