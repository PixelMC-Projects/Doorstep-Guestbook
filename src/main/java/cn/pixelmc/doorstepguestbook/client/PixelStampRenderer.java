package cn.pixelmc.doorstepguestbook.client;

import cn.pixelmc.doorstepguestbook.model.GuestbookStamp;

import net.minecraft.client.gui.GuiGraphics;

/**
 * Renders handcrafted 2x-supersampled pixel stamps, sculpted crimson wax "Thanked" seals, and
 * gilded pin badges from the guestbook GUI atlases.
 */
public final class PixelStampRenderer {
    private PixelStampRenderer() {}

    /** Renders a stamp icon for the visitor stamp picker (upright clean ink impression). */
    public static void drawPickerStamp(
            GuiGraphics graphics, GuestbookStamp stamp, int x, int y, int size) {
        if (stamp == null || stamp == GuestbookStamp.NONE) {
            int offset = (size - GuestbookUiAtlas.ICON_SIZE) / 2;
            GuestbookUiAtlas.drawMiniIcon(
                    graphics, x + offset, y + offset, GuestbookUiAtlas.ICON_NO_STAMP_U);
            return;
        }
        GuestbookUiAtlas.drawStampSprite(graphics, stamp, x, y, size, false);
    }

    /**
     * Renders a hand-pressed, slightly tilted weathered stamp mark on a visitor note card with
     * optional spring-bounce scale animation.
     */
    public static void drawStampedMark(
            GuiGraphics graphics, GuestbookStamp stamp, int x, int y, int size, float scaleAnim) {
        if (stamp == null || stamp == GuestbookStamp.NONE) {
            return;
        }
        if (Math.abs(scaleAnim - 1.0F) < 0.002F) {
            GuestbookUiAtlas.drawStampSprite(graphics, stamp, x, y, size, true);
            return;
        }
        float cx = x + size * 0.5F;
        float cy = y + size * 0.5F;
        graphics.pose().pushPose();
        graphics.pose().translate(cx, cy, 0.0F);
        graphics.pose().scale(scaleAnim, scaleAnim, 1.0F);
        graphics.pose().translate(-cx, -cy, 0.0F);
        GuestbookUiAtlas.drawStampSprite(graphics, stamp, x, y, size, true);
        graphics.pose().popPose();
    }

    /** Legacy signature delegated to the high-resolution stamp sprite sheet. */
    public static void drawStamp(
            GuiGraphics graphics,
            GuestbookStamp stamp,
            int x,
            int y,
            int pixelScale,
            boolean pressed) {
        int size = Math.max(16, 16 * Math.max(1, pixelScale));
        if (pressed) {
            drawStampedMark(graphics, stamp, x, y, size, 1.0F);
        } else {
            drawPickerStamp(graphics, stamp, x, y, size);
        }
    }

    /** Draws the sculpted crimson wax "Thanked" seal with optional press-bounce scaling. */
    public static void drawThankSeal(GuiGraphics graphics, int x, int y, float scaleAnim) {
        if (Math.abs(scaleAnim - 1.0F) < 0.002F) {
            GuestbookUiAtlas.drawWaxSeal(graphics, x, y);
            return;
        }
        float cx = x + GuestbookUiAtlas.WAX_SEAL_SIZE * 0.5F;
        float cy = y + GuestbookUiAtlas.WAX_SEAL_SIZE * 0.5F;
        graphics.pose().pushPose();
        graphics.pose().translate(cx, cy, 0.0F);
        graphics.pose().scale(scaleAnim, scaleAnim, 1.0F);
        graphics.pose().translate(-cx, -cy, 0.0F);
        GuestbookUiAtlas.drawWaxSeal(graphics, x, y);
        graphics.pose().popPose();
    }

    public static void drawThankSeal(GuiGraphics graphics, int x, int y) {
        drawThankSeal(graphics, x, y, 1.0F);
    }

    /** Draws the gilded pin badge on pinned notes. */
    public static void drawPinBadge(GuiGraphics graphics, int x, int y) {
        GuestbookUiAtlas.drawPinBadge(graphics, x, y);
    }
}
