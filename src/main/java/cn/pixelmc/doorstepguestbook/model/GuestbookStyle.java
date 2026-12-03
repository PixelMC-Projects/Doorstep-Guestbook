package cn.pixelmc.doorstepguestbook.model;

public enum GuestbookStyle {
    TABLETOP("tabletop"),
    PEDESTAL("pedestal"),
    WALL("wall");

    private final String id;

    GuestbookStyle(String id) {
        this.id = id;
    }

    public String getId() {
        return id;
    }

    public static GuestbookStyle byId(String id) {
        if (id != null) {
            for (GuestbookStyle style : values()) {
                if (style.id.equals(id)) {
                    return style;
                }
            }
        }
        return TABLETOP;
    }
}
