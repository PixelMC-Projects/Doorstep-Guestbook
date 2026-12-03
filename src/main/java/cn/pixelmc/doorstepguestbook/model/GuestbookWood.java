package cn.pixelmc.doorstepguestbook.model;

/**
 * Six vanilla wood variants paired with bespoke leather cover, ribbon, jade/stone stamp, and pixel
 * journal UI trim palettes.
 */
public enum GuestbookWood {
    OAK("oak", 0xFF7B2028, 0xFF521319, 0xFFD8A832, 0xFFC8323A),
    SPRUCE("spruce", 0xFF224E32, 0xFF153420, 0xFFD9A630, 0xFFC6363C),
    BIRCH("birch", 0xFF284878, 0xFF193054, 0xFFE2BA46, 0xFF3A68B4),
    DARK_OAK("dark_oak", 0xFF4A204C, 0xFF2E1230, 0xFFD8A430, 0xFFA22836),
    CHERRY("cherry", 0xFFA64662, 0xFF762C42, 0xFFE8BF54, 0xFFDF6C88),
    BAMBOO("bamboo", 0xFF2B6254, 0xFF1B4238, 0xFFE0B43E, 0xFFD03E36);

    private final String id;
    private final int coverColor;
    private final int coverBorderColor;
    private final int goldTrimColor;
    private final int ribbonColor;

    GuestbookWood(
            String id, int coverColor, int coverBorderColor, int goldTrimColor, int ribbonColor) {
        this.id = id;
        this.coverColor = coverColor;
        this.coverBorderColor = coverBorderColor;
        this.goldTrimColor = goldTrimColor;
        this.ribbonColor = ribbonColor;
    }

    public String getId() {
        return id;
    }

    public int getCoverColor() {
        return coverColor;
    }

    public int getCoverBorderColor() {
        return coverBorderColor;
    }

    public int getGoldTrimColor() {
        return goldTrimColor;
    }

    public int getRibbonColor() {
        return ribbonColor;
    }

    public String blockPath(GuestbookStyle style) {
        return style.getId() + "_guestbook_" + id;
    }

    public static GuestbookWood byId(String id) {
        if (id != null) {
            for (GuestbookWood wood : values()) {
                if (wood.id.equals(id)) {
                    return wood;
                }
            }
        }
        return OAK;
    }
}
