package cn.pixelmc.doorstepguestbook.model;

/** Preset vanilla-style pixel stamps visitors can press next to their note. */
public enum GuestbookStamp {
    NONE("none", 0xFF8C7A5C),
    FOOTPRINT("footprint", 0xFF7A5638),
    HEART("heart", 0xFFC43B42),
    HOUSE("house", 0xFF4A7844),
    STAR("star", 0xFFD19624),
    COMPASS("compass", 0xFF3A6A94),
    LANTERN("lantern", 0xFFCC7228);

    private final String id;
    private final int inkColor;

    GuestbookStamp(String id, int inkColor) {
        this.id = id;
        this.inkColor = inkColor;
    }

    public String getId() {
        return id;
    }

    public int getInkColor() {
        return inkColor;
    }

    public String translationKey() {
        return "stamp.doorstepguestbook." + id;
    }

    public static GuestbookStamp byId(String id) {
        if (id != null) {
            for (GuestbookStamp stamp : values()) {
                if (stamp.id.equals(id)) {
                    return stamp;
                }
            }
        }
        return NONE;
    }
}
