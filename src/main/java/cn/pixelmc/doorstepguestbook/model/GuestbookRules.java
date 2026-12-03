package cn.pixelmc.doorstepguestbook.model;

import java.util.UUID;

/** Pure sanitization, validation, and permission rules shared by server & unit checks. */
public final class GuestbookRules {
    public static final int DEFAULT_MAX_ENTRIES = 64;
    public static final int DEFAULT_MAX_TITLE_LENGTH = 32;
    public static final int DEFAULT_MAX_WELCOME_LENGTH = 160;
    public static final int DEFAULT_MAX_MESSAGE_LENGTH = 140;
    public static final int DEFAULT_COOLDOWN_SECONDS = 30;

    private GuestbookRules() {}

    public static String sanitizeSingleLine(String raw, int maxLen) {
        if (raw == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        boolean prevSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\u00A7') {
                if (i + 1 < raw.length()) {
                    i++;
                }
                continue;
            }
            if (c == '\r' || c == '\n' || c == '\t') {
                c = ' ';
            }
            if (c < 0x20 || c == 0x7F) {
                continue;
            }
            if (c == ' ') {
                if (out.length() == 0 || prevSpace) {
                    continue;
                }
                prevSpace = true;
            } else {
                prevSpace = false;
            }
            out.append(c);
            if (out.length() >= maxLen) {
                break;
            }
        }
        int end = out.length();
        while (end > 0 && out.charAt(end - 1) == ' ') {
            end--;
        }
        return out.substring(0, end);
    }

    public static String sanitizeMultiLine(String raw, int maxLen, int maxLines) {
        if (raw == null) {
            return "";
        }
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder out = new StringBuilder();
        int lines = 1;
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c == '\u00A7') {
                if (i + 1 < normalized.length()) {
                    i++;
                }
                continue;
            }
            if (c == '\n') {
                if (lines >= maxLines) {
                    break;
                }
                lines++;
                out.append('\n');
            } else if (c >= 0x20 && c != 0x7F) {
                out.append(c);
            }
            if (out.length() >= maxLen) {
                break;
            }
        }
        return out.toString().trim();
    }

    public static boolean isOwnerOrAdmin(UUID actorUuid, boolean isAdmin, UUID ownerUuid) {
        if (isAdmin) {
            return true;
        }
        return actorUuid != null && ownerUuid != null && actorUuid.equals(ownerUuid);
    }

    public static boolean canDeleteEntry(
            UUID actorUuid,
            boolean isAdmin,
            UUID ownerUuid,
            UUID entryAuthorUuid,
            boolean allowVisitorDeleteOwn) {
        if (isOwnerOrAdmin(actorUuid, isAdmin, ownerUuid)) {
            return true;
        }
        return allowVisitorDeleteOwn
                && actorUuid != null
                && entryAuthorUuid != null
                && actorUuid.equals(entryAuthorUuid);
    }

    public static long remainingCooldownMs(long lastSubmitMs, long nowMs, int cooldownSeconds) {
        if (cooldownSeconds <= 0 || lastSubmitMs <= 0L) {
            return 0L;
        }
        long elapsed = nowMs - lastSubmitMs;
        long required = cooldownSeconds * 1000L;
        return elapsed >= required ? 0L : (required - elapsed);
    }
}
