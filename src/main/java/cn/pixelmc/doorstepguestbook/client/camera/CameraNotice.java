package cn.pixelmc.doorstepguestbook.client.camera;

import cn.pixelmc.doorstepguestbook.client.GuestbookUiAtlas;
import cn.pixelmc.doorstepguestbook.client.camera.CameraReceipt.Kind;
import cn.pixelmc.doorstepguestbook.client.guide.DoorstepGuideBridge;

import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Short-lived native guestbook toast receipt. Never drawn in the world pass or into the clean
 * photograph. Reuses {@link GuestbookUiAtlas#drawToastBg} and Minecraft's native font so HUD
 * notifications match the hardcover guestbook across all resolutions and GUI scales.
 */
final class CameraNotice {
    private CameraNotice() {}

    private static CameraReceipt current;
    private static long start, shown;
    private static boolean reduced;

    static void waiting() {
        push(Kind.WAIT, "正在开启远程取景…");
    }

    static void endWait() {
        if (current != null && current.kind() == Kind.WAIT) clear();
    }

    static void info(String text) {
        push(Kind.INFO, text);
    }

    static void saved(String text) {
        push(Kind.SAVED, text);
    }

    static void error(String text) {
        push(Kind.ERROR, text);
    }

    static void push(Kind kind, String text) {
        clear();
        if (text == null || text.isBlank()) return;
        current = new CameraReceipt(kind, text);
        start = System.nanoTime() + (kind == Kind.WAIT ? 230_000_000L : 0L);
        reduced = DoorstepGuideBridge.reducedMotion();
    }

    static void clear() {
        current = null;
        shown = 0;
    }

    static void tick(long now) {
        if (current == null) return;
        if (now - start > 20_000_000_000L
                || shown != 0 && now - shown > current.durationMs() * 1_000_000L) clear();
    }

    static void draw(GuiGraphics gui) {
        if (current == null) return;
        long now = System.nanoTime();
        if (now < start) return;
        var mc = Minecraft.getInstance();
        if (mc.screen != null || mc.getOverlay() != null || mc.player == null || mc.options.hideGui)
            return;
        CameraReceipt slip = current;
        if (shown == 0) shown = now;
        float elapsed = (now - shown) / 1_000_000f;
        float alpha =
                reduced
                        ? 1f
                        : Math.max(
                                0f,
                                Math.min(
                                        1f,
                                        Math.min(
                                                elapsed / 165f,
                                                (slip.durationMs() - elapsed) / 225f)));
        if (alpha <= 0.02f) return;

        int maxW = Math.max(120, Math.min(280, gui.guiWidth() - 24));
        String msg = slip.message();
        int textW = mc.font.width(msg);
        if (textW > maxW - 22) {
            msg = mc.font.plainSubstrByWidth(msg, Math.max(24, maxW - 28)) + "…";
            textW = mc.font.width(msg);
        }
        int boxW = Math.min(maxW, Math.max(108, textW + 22));
        int boxH = 20;
        int x = (gui.guiWidth() - boxW) / 2;
        int y = Math.round(12 - (1f - alpha) * 4f);

        int inkColor =
                switch (slip.kind()) {
                    case SAVED -> GuestbookUiAtlas.INK_TOAST_SUCCESS;
                    case ERROR -> GuestbookUiAtlas.INK_TOAST_ERROR;
                    case INFO, WAIT -> GuestbookUiAtlas.INK_ON_PRIMARY;
                };

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, alpha);
        GuestbookUiAtlas.drawToastBg(gui, x, y, boxW, boxH);
        int textX = x + (boxW - textW) / 2;
        int textY = y + (boxH - 8) / 2;
        gui.drawString(mc.font, msg, textX, textY, inkColor, false);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }
}
