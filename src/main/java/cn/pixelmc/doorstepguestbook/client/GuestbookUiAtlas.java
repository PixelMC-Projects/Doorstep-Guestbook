package cn.pixelmc.doorstepguestbook.client;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.model.GuestbookStamp;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;

import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import java.util.EnumMap;
import java.util.Map;

/**
 * Central atlas & 2x-supersampled rendering helpers for the handcrafted parchment guestbook GUI.
 *
 * <p>All texture coordinates below are defined in logical GUI pixels and multiplied by 2 when
 * sampling the 2x-resolution PNG sheets delivered in {@code textures/gui/}.
 */
public final class GuestbookUiAtlas {
    // === Global Book Logical Geometry ===
    public static final int BOOK_W = 368;
    public static final int BOOK_H = 228;
    public static final int COVER_W = 384;
    public static final int COVER_H = 256;
    public static final int COVER_OFFSET_X = -8;
    public static final int COVER_OFFSET_Y = -6;

    // === Texture Source Dimensions (2x Supersampled) ===
    public static final int COVER_TEX_W = 768;
    public static final int COVER_TEX_H = 512;
    public static final int PAGES_TEX_W = 736;
    public static final int PAGES_TEX_H = 456;
    public static final int WIDGETS_TEX_W = 512;
    public static final int WIDGETS_TEX_H = 512;
    public static final int STAMPS_TEX_W = 288;
    public static final int STAMPS_TEX_H = 96;
    public static final int STAMP_CELL_SRC = 48;

    // === Warm Ink Palette (Zero Pure Black, No Drop Shadows on Paper) ===
    public static final int INK_TITLE = 0xFF352417;
    public static final int INK_BODY = 0xFF423122;
    public static final int INK_MUTED = 0xFF7B654B;
    public static final int INK_PLACEHOLDER = 0xFF9E896E;
    public static final int INK_ACCENT = 0xFFA32E32;
    public static final int INK_SUCCESS = 0xFF2E6B42;
    public static final int INK_WARNING = 0xFFC86A22;
    public static final int INK_GOLD = 0xFFD4A034;
    public static final int INK_ON_PRIMARY = 0xFFFBF3E4;
    public static final int INK_ON_PRIMARY_DISABLED = 0xFFCDBEA8;
    public static final int INK_ON_STATUS = 0xFFF5F8F0;
    public static final int INK_TOAST_SUCCESS = 0xFFC8EBC0;
    public static final int INK_TOAST_ERROR = 0xFFFFB5A8;
    public static final int PAPER_RULE_LINE = 0x249B825E;
    public static final int SELECTION_FILL = 0x55D4A038;

    // === Textures ===
    private static final Map<GuestbookWood, ResourceLocation> COVER_TEXTURES =
            new EnumMap<>(GuestbookWood.class);
    public static final ResourceLocation BOOK_PAGES = tex("book_pages");
    public static final ResourceLocation WIDGETS = tex("widgets");
    public static final ResourceLocation STAMPS = tex("stamps");

    static {
        for (GuestbookWood wood : GuestbookWood.values()) {
            COVER_TEXTURES.put(wood, tex("book_cover_" + wood.getId()));
        }
    }

    // === Widgets Logical UVs (on 256x256 logical / 512x512 source sheet) ===
    public static final int BTN_W = 48;
    public static final int BTN_H = 20;
    public static final int BTN_SLICE = 5;
    public static final int BTN_PRIMARY_V = 0;
    public static final int BTN_SECONDARY_V = 22;
    public static final int BTN_STATUS_V = 44;

    public static final int TAB_W = 48;
    public static final int TAB_H = 20;
    public static final int TAB_SLICE = 5;
    public static final int TAB_V = 68;
    public static final int TAB_NORMAL_U = 0;
    public static final int TAB_HOVER_U = 50;
    public static final int TAB_ACTIVE_U = 100;

    public static final int CURL_W = 24;
    public static final int CURL_H = 18;
    public static final int CURL_V = 92;
    public static final int CURL_LEFT_U = 0;
    public static final int CURL_RIGHT_U = 80;
    public static final int CURL_STRIDE = 26;

    public static final int CLOSE_SIZE = 18;
    public static final int CLOSE_V = 92;
    public static final int CLOSE_BASE_U = 162;
    public static final int CLOSE_STRIDE = 20;

    public static final int CARD_SRC = 48;
    public static final int CARD_SLICE = 8;
    public static final int CARD_V = 118;
    public static final int CARD_NORMAL_U = 0;
    public static final int CARD_PINNED_U = 52;

    public static final int INPUT_SRC = 48;
    public static final int INPUT_SLICE = 6;
    public static final int INPUT_V = 118;
    public static final int INPUT_UNFOCUSED_U = 104;
    public static final int INPUT_FOCUSED_U = 156;

    public static final int FRAME_OWNER_U = 208;
    public static final int FRAME_OWNER_V = 118;
    public static final int FRAME_OWNER_SIZE = 24;
    public static final int FRAME_VISITOR_U = 208;
    public static final int FRAME_VISITOR_V = 144;
    public static final int FRAME_VISITOR_SIZE = 20;

    public static final int DIVIDER_U = 0;
    public static final int DIVIDER_V = 170;
    public static final int DIVIDER_W = 128;
    public static final int DIVIDER_H = 8;

    public static final int STAMP_SLOT_SIZE = 20;
    public static final int STAMP_SLOT_V = 182;
    public static final int STAMP_SLOT_NORMAL_U = 0;
    public static final int STAMP_SLOT_HOVER_U = 22;
    public static final int STAMP_SLOT_SELECTED_U = 44;

    public static final int WAX_SEAL_U = 68;
    public static final int WAX_SEAL_V = 182;
    public static final int WAX_SEAL_SIZE = 18;

    public static final int PIN_BADGE_U = 90;
    public static final int PIN_BADGE_V = 182;
    public static final int PIN_BADGE_SIZE = 14;

    public static final int STATUS_DOT_V = 182;
    public static final int STATUS_DOT_OPEN_U = 108;
    public static final int STATUS_DOT_CLOSED_U = 118;
    public static final int STATUS_DOT_SIZE = 8;

    public static final int MINI_BTN_V = 182;
    public static final int MINI_BTN_NORMAL_U = 130;
    public static final int MINI_BTN_HOVER_U = 146;
    public static final int MINI_BTN_SIZE = 14;

    public static final int ICON_SIZE = 10;
    public static final int ICON_V = 206;
    public static final int ICON_PIN_GRAY_U = 0;
    public static final int ICON_PIN_GOLD_U = 12;
    public static final int ICON_THANK_GRAY_U = 24;
    public static final int ICON_THANK_RED_U = 36;
    public static final int ICON_DELETE_GRAY_U = 48;
    public static final int ICON_DELETE_RED_U = 60;
    public static final int ICON_QUILL_U = 72;
    public static final int ICON_BOOK_U = 84;
    public static final int ICON_NO_STAMP_U = 96;

    public static final int TOAST_U = 112;
    public static final int TOAST_V = 204;
    public static final int TOAST_W = 48;
    public static final int TOAST_H = 20;
    public static final int TOAST_SLICE = 6;

    public enum ButtonVariant {
        PRIMARY(BTN_PRIMARY_V),
        SECONDARY(BTN_SECONDARY_V),
        STATUS(BTN_STATUS_V);

        final int logicalV;

        ButtonVariant(int logicalV) {
            this.logicalV = logicalV;
        }
    }

    public enum ControlState {
        NORMAL(0),
        HOVER(1),
        PRESSED(2),
        DISABLED(3);

        final int index;

        ControlState(int index) {
            this.index = index;
        }
    }

    private GuestbookUiAtlas() {}

    private static ResourceLocation tex(String name) {
        return ResourceLocation.fromNamespaceAndPath(
                DoorstepGuestbookMod.MOD_ID, "textures/gui/" + name + ".png");
    }

    public static ResourceLocation coverTexture(GuestbookWood wood) {
        return COVER_TEXTURES.getOrDefault(wood, COVER_TEXTURES.get(GuestbookWood.OAK));
    }

    public static void drawBookCover(GuiGraphics g, GuestbookWood wood, int bookLeft, int bookTop) {
        blitFull(
                g,
                coverTexture(wood),
                bookLeft + COVER_OFFSET_X,
                bookTop + COVER_OFFSET_Y,
                COVER_W,
                COVER_H,
                COVER_TEX_W,
                COVER_TEX_H);
    }

    public static void drawBookPages(GuiGraphics g, int bookLeft, int bookTop) {
        blitFull(g, BOOK_PAGES, bookLeft, bookTop, BOOK_W, BOOK_H, PAGES_TEX_W, PAGES_TEX_H);
    }

    public static void drawButton(
            GuiGraphics g, int x, int y, int w, int h, ButtonVariant variant, ControlState state) {
        int u = state.index * BTN_W;
        blitNineSlice2x(
                g,
                WIDGETS,
                x,
                y,
                w,
                h,
                u,
                variant.logicalV,
                BTN_W,
                BTN_H,
                BTN_SLICE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawBookmarkTab(
            GuiGraphics g, int x, int y, int w, int h, boolean active, boolean hovered) {
        int u = active ? TAB_ACTIVE_U : (hovered ? TAB_HOVER_U : TAB_NORMAL_U);
        blitNineSlice2x(
                g,
                WIDGETS,
                x,
                y,
                w,
                h,
                u,
                TAB_V,
                TAB_W,
                TAB_H,
                TAB_SLICE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawPageCurl(GuiGraphics g, int x, int y, boolean left, ControlState state) {
        int idx = Math.min(2, state.index);
        int u = (left ? CURL_LEFT_U : CURL_RIGHT_U) + idx * CURL_STRIDE;
        blit2x(
                g,
                WIDGETS,
                x,
                y,
                CURL_W,
                CURL_H,
                u,
                CURL_V,
                CURL_W,
                CURL_H,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawCloseButton(GuiGraphics g, int x, int y, ControlState state) {
        int idx = Math.min(2, state.index);
        int u = CLOSE_BASE_U + idx * CLOSE_STRIDE;
        blit2x(
                g,
                WIDGETS,
                x,
                y,
                CLOSE_SIZE,
                CLOSE_SIZE,
                u,
                CLOSE_V,
                CLOSE_SIZE,
                CLOSE_SIZE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawNoteCard(GuiGraphics g, int x, int y, int w, int h, boolean pinned) {
        int u = pinned ? CARD_PINNED_U : CARD_NORMAL_U;
        blitNineSlice2x(
                g,
                WIDGETS,
                x,
                y,
                w,
                h,
                u,
                CARD_V,
                CARD_SRC,
                CARD_SRC,
                CARD_SLICE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawInputBox(GuiGraphics g, int x, int y, int w, int h, boolean focused) {
        int u = focused ? INPUT_FOCUSED_U : INPUT_UNFOCUSED_U;
        blitNineSlice2x(
                g,
                WIDGETS,
                x,
                y,
                w,
                h,
                u,
                INPUT_V,
                INPUT_SRC,
                INPUT_SRC,
                INPUT_SLICE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawAvatarFrame(GuiGraphics g, int x, int y, boolean ownerFrame) {
        int u = ownerFrame ? FRAME_OWNER_U : FRAME_VISITOR_U;
        int v = ownerFrame ? FRAME_OWNER_V : FRAME_VISITOR_V;
        int size = ownerFrame ? FRAME_OWNER_SIZE : FRAME_VISITOR_SIZE;
        blit2x(g, WIDGETS, x, y, size, size, u, v, size, size, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    public static void drawTitleDivider(GuiGraphics g, int x, int y) {
        blit2x(
                g,
                WIDGETS,
                x,
                y,
                DIVIDER_W,
                DIVIDER_H,
                DIVIDER_U,
                DIVIDER_V,
                DIVIDER_W,
                DIVIDER_H,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawStampSlot(
            GuiGraphics g, int x, int y, boolean selected, boolean hovered) {
        int u =
                selected
                        ? STAMP_SLOT_SELECTED_U
                        : (hovered ? STAMP_SLOT_HOVER_U : STAMP_SLOT_NORMAL_U);
        blit2x(
                g,
                WIDGETS,
                x,
                y,
                STAMP_SLOT_SIZE,
                STAMP_SLOT_SIZE,
                u,
                STAMP_SLOT_V,
                STAMP_SLOT_SIZE,
                STAMP_SLOT_SIZE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawWaxSeal(GuiGraphics g, int x, int y) {
        blit2x(
                g,
                WIDGETS,
                x,
                y,
                WAX_SEAL_SIZE,
                WAX_SEAL_SIZE,
                WAX_SEAL_U,
                WAX_SEAL_V,
                WAX_SEAL_SIZE,
                WAX_SEAL_SIZE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawPinBadge(GuiGraphics g, int x, int y) {
        blit2x(
                g,
                WIDGETS,
                x,
                y,
                PIN_BADGE_SIZE,
                PIN_BADGE_SIZE,
                PIN_BADGE_U,
                PIN_BADGE_V,
                PIN_BADGE_SIZE,
                PIN_BADGE_SIZE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawStatusDot(GuiGraphics g, int x, int y, boolean open) {
        int u = open ? STATUS_DOT_OPEN_U : STATUS_DOT_CLOSED_U;
        blit2x(
                g,
                WIDGETS,
                x,
                y,
                STATUS_DOT_SIZE,
                STATUS_DOT_SIZE,
                u,
                STATUS_DOT_V,
                STATUS_DOT_SIZE,
                STATUS_DOT_SIZE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawMiniActionBg(GuiGraphics g, int x, int y, boolean hovered) {
        int u = hovered ? MINI_BTN_HOVER_U : MINI_BTN_NORMAL_U;
        blit2x(
                g,
                WIDGETS,
                x,
                y,
                MINI_BTN_SIZE,
                MINI_BTN_SIZE,
                u,
                MINI_BTN_V,
                MINI_BTN_SIZE,
                MINI_BTN_SIZE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawMiniIcon(GuiGraphics g, int x, int y, int iconLogicalU) {
        blit2x(
                g,
                WIDGETS,
                x,
                y,
                ICON_SIZE,
                ICON_SIZE,
                iconLogicalU,
                ICON_V,
                ICON_SIZE,
                ICON_SIZE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawToastBg(GuiGraphics g, int x, int y, int w, int h) {
        blitNineSlice2x(
                g,
                WIDGETS,
                x,
                y,
                w,
                h,
                TOAST_U,
                TOAST_V,
                TOAST_W,
                TOAST_H,
                TOAST_SLICE,
                WIDGETS_TEX_W,
                WIDGETS_TEX_H);
    }

    public static void drawStampSprite(
            GuiGraphics g, GuestbookStamp stamp, int x, int y, int dstSize, boolean stampedStyle) {
        int col = stampColumn(stamp);
        if (col < 0) {
            return;
        }
        int srcU = col * STAMP_CELL_SRC;
        int srcV = stampedStyle ? STAMP_CELL_SRC : 0;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(
                STAMPS,
                x,
                y,
                dstSize,
                dstSize,
                (float) srcU,
                (float) srcV,
                STAMP_CELL_SRC,
                STAMP_CELL_SRC,
                STAMPS_TEX_W,
                STAMPS_TEX_H);
    }

    public static int stampColumn(GuestbookStamp stamp) {
        if (stamp == null) {
            return -1;
        }
        return switch (stamp) {
            case FOOTPRINT -> 0;
            case HEART -> 1;
            case HOUSE -> 2;
            case STAR -> 3;
            case COMPASS -> 4;
            case LANTERN -> 5;
            case NONE -> -1;
        };
    }

    public static void blitFull(
            GuiGraphics g,
            ResourceLocation texture,
            int x,
            int y,
            int dstW,
            int dstH,
            int texW,
            int texH) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(texture, x, y, dstW, dstH, 0.0F, 0.0F, texW, texH, texW, texH);
    }

    public static void blit2x(
            GuiGraphics g,
            ResourceLocation texture,
            int x,
            int y,
            int dstW,
            int dstH,
            int logicalU,
            int logicalV,
            int logicalSrcW,
            int logicalSrcH,
            int texW,
            int texH) {
        if (dstW <= 0 || dstH <= 0 || logicalSrcW <= 0 || logicalSrcH <= 0) {
            return;
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(
                texture,
                x,
                y,
                dstW,
                dstH,
                logicalU * 2.0F,
                logicalV * 2.0F,
                logicalSrcW * 2,
                logicalSrcH * 2,
                texW,
                texH);
    }

    public static void blitNineSlice2x(
            GuiGraphics g,
            ResourceLocation texture,
            int x,
            int y,
            int w,
            int h,
            int logicalU,
            int logicalV,
            int logicalSrcW,
            int logicalSrcH,
            int slice,
            int texW,
            int texH) {
        if (w <= 0 || h <= 0) {
            return;
        }
        int sL = Math.min(slice, w / 2);
        int sR = Math.min(slice, w - sL);
        int sT = Math.min(slice, h / 2);
        int sB = Math.min(slice, h - sT);
        int midW = w - sL - sR;
        int midH = h - sT - sB;
        int srcMidW = Math.max(1, logicalSrcW - slice * 2);
        int srcMidH = Math.max(1, logicalSrcH - slice * 2);

        // Corners
        blit2x(g, texture, x, y, sL, sT, logicalU, logicalV, sL, sT, texW, texH);
        blit2x(
                g,
                texture,
                x + w - sR,
                y,
                sR,
                sT,
                logicalU + logicalSrcW - sR,
                logicalV,
                sR,
                sT,
                texW,
                texH);
        blit2x(
                g,
                texture,
                x,
                y + h - sB,
                sL,
                sB,
                logicalU,
                logicalV + logicalSrcH - sB,
                sL,
                sB,
                texW,
                texH);
        blit2x(
                g,
                texture,
                x + w - sR,
                y + h - sB,
                sR,
                sB,
                logicalU + logicalSrcW - sR,
                logicalV + logicalSrcH - sB,
                sR,
                sB,
                texW,
                texH);

        // Edges
        if (midW > 0) {
            blit2x(
                    g,
                    texture,
                    x + sL,
                    y,
                    midW,
                    sT,
                    logicalU + slice,
                    logicalV,
                    srcMidW,
                    sT,
                    texW,
                    texH);
            blit2x(
                    g,
                    texture,
                    x + sL,
                    y + h - sB,
                    midW,
                    sB,
                    logicalU + slice,
                    logicalV + logicalSrcH - sB,
                    srcMidW,
                    sB,
                    texW,
                    texH);
        }
        if (midH > 0) {
            blit2x(
                    g,
                    texture,
                    x,
                    y + sT,
                    sL,
                    midH,
                    logicalU,
                    logicalV + slice,
                    sL,
                    srcMidH,
                    texW,
                    texH);
            blit2x(
                    g,
                    texture,
                    x + w - sR,
                    y + sT,
                    sR,
                    midH,
                    logicalU + logicalSrcW - sR,
                    logicalV + slice,
                    sR,
                    srcMidH,
                    texW,
                    texH);
        }

        // Center
        if (midW > 0 && midH > 0) {
            blit2x(
                    g,
                    texture,
                    x + sL,
                    y + sT,
                    midW,
                    midH,
                    logicalU + slice,
                    logicalV + slice,
                    srcMidW,
                    srcMidH,
                    texW,
                    texH);
        }
    }
}
