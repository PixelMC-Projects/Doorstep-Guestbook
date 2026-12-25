package cn.pixelmc.doorstepguestbook.client.camera;

import cn.pixelmc.doorstepguestbook.client.GuestbookUiAtlas;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraClientBridge.ActiveTicket;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Box;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.NativeBookFrame;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.NativeReviewLayout;
import cn.pixelmc.doorstepguestbook.client.guide.DoorstepGuideBridge;
import cn.pixelmc.doorstepguestbook.client.guide.LandmarkGuideState;
import cn.pixelmc.doorstepguestbook.client.landmark.LandmarkOwnerSession;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoCodec;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSpec;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.storage.LevelResource;

import org.lwjgl.glfw.GLFW;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Immediate post-shutter review screen unified with the native hardcover Doorstep Guestbook UI
 * ({@link GuestbookUiAtlas}), sharing its exact 368x228 book dimensions, red-gold leather cover,
 * cream parchment pages, native buttons, typography, and adaptive GUI scaling.
 *
 * <p>Supports in-place retake, discard (without saving or uploading), and explicit confirm (encodes
 * once at 1280x800, saves to local album, and binds directly to the origin desk over chunked upload
 * without requiring the player to walk back or triggering public landmark publication).
 */
public final class LandmarkPhotoReviewScreen extends Screen
        implements LandmarkCameraClientBridge.UploadListener {
    private static final ResourceLocation PREVIEW_TEX_ID =
            ResourceLocation.fromNamespaceAndPath("doorstepguestbook", "dynamic/landmark_preview");

    private final ActiveTicket ticket;
    private final long connectionEpoch;
    private final int sourceCropW;
    private final int sourceCropH;
    private final long shutterAtNs;
    private BufferedImage scaledPreviewRgb;
    private DynamicTexture previewTexture;
    private LandmarkPhotoCodec.EncodeResult cachedEncoded;

    private boolean busy;
    private boolean uploading;
    private boolean committed;
    private boolean ticketInvalidated;
    private final AtomicBoolean encodeCanceled = new AtomicBoolean(false);
    private final AtomicBoolean savedToAlbum = new AtomicBoolean(false);
    private String statusText;
    private float progress = -1;
    private boolean statusError;

    private final LandmarkGuideState reviewGuide =
            new LandmarkGuideState(LandmarkGuideState.TOPIC_CAMERA);
    private final boolean reduced = DoorstepGuideBridge.reducedMotion();
    private int keyboardIndex = -1;
    private boolean shutterKeyHeld;
    private boolean guideKeyDown;
    private int pressedChoice = -1;
    private boolean pressedClose;

    private static boolean enterDown() {
        var window = Minecraft.getInstance().getWindow().getWindow();
        return com.mojang.blaze3d.platform.InputConstants.isKeyDown(window, GLFW.GLFW_KEY_ENTER)
                || com.mojang.blaze3d.platform.InputConstants.isKeyDown(
                        window, GLFW.GLFW_KEY_KP_ENTER);
    }

    /**
     * Retained for controller compatibility; native atlas rendering needs no pre-rasterized plate.
     */
    static void prepare(ActiveTicket ticket, int width, int height) {}

    /** Retained for controller cleanup compatibility. */
    static void clearPrepared() {}

    static String explanation(boolean registered, boolean textOnly) {
        if (!registered) return "确认后存入本地相册并绑回原台草稿，还没登记前不会公开。";
        if (textOnly) return "确认后存入本地相册并存为原台草稿，回台开启「附图」并保存后才会公开。";
        return "确认后存入本地相册，并直接替换该地标当前公开的照片。";
    }

    private static String stampDisplayName(String stampId) {
        return switch (stampId == null ? "" : stampId) {
            case "cherry" -> "樱桥";
            case "coast" -> "海灯";
            case "wheat" -> "麦田";
            case "moss" -> "萤林";
            case "star" -> "星轨";
            default -> "雪驿";
        };
    }

    public LandmarkPhotoReviewScreen(
            ActiveTicket ticket,
            NativeImage previewImage1280x800,
            BufferedImage scaledRgb1280x800,
            int sourceCropW,
            int sourceCropH,
            long shutterAtNs) {
        super(Component.literal("照片确认"));
        this.ticket = ticket;
        this.statusText =
                explanation(
                        LandmarkOwnerSession.isRegistered(ticket.deskId()),
                        LandmarkOwnerSession.isRegisteredTextOnly(ticket.deskId()));
        this.connectionEpoch = LandmarkCameraClientBridge.connectionEpoch();
        // A held shutter key must not auto-confirm on the first GLFW repeat.
        this.shutterKeyHeld = enterDown();
        this.scaledPreviewRgb = scaledRgb1280x800;
        this.sourceCropW = sourceCropW;
        this.sourceCropH = sourceCropH;
        this.shutterAtNs = shutterAtNs;
        this.previewTexture = new DynamicTexture(previewImage1280x800);
        Minecraft.getInstance().getTextureManager().register(PREVIEW_TEX_ID, this.previewTexture);
        this.previewTexture.setFilter(true, false);
        this.reviewGuide.maybeOffer(true, System.currentTimeMillis());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private NativeReviewLayout layout() {
        return LandmarkCameraGeometry.nativeReview(Math.max(1, width), Math.max(1, height));
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        if (previewTexture == null) return;
        renderBackground(gui);

        NativeReviewLayout layout = layout();
        NativeBookFrame frame = layout.frame();
        long nowNs = System.nanoTime();
        long nowMs = System.currentTimeMillis();
        float appear = reveal(nowNs - shutterAtNs);
        float openScale = reduced ? 1.0f : (0.97f + 0.03f * appear);
        float renderScale = frame.uiScale() * openScale;
        float cx = width * 0.5f;
        float cy = height * 0.5f;

        double lx = (mouseX - cx) / Math.max(0.25f, renderScale) + cx;
        double ly = (mouseY - cy) / Math.max(0.25f, renderScale) + cy;
        int localMouseX = (int) Math.round(lx);
        int localMouseY = (int) Math.round(ly);

        boolean helpActive = !busy && !ticketInvalidated && reviewGuide.isActive();
        boolean inviteVisible =
                !busy
                        && !ticketInvalidated
                        && !statusError
                        && !helpActive
                        && reviewGuide.isInviteVisible(nowMs);

        gui.pose().pushPose();
        gui.pose().translate(cx, cy, 0.0f);
        gui.pose().scale(renderScale, renderScale, 1.0f);
        gui.pose().translate(-cx, -cy, 0.0f);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 0.35f + 0.65f * appear);

        int bl = frame.bookLeft();
        int bt = frame.bookTop();

        // 1. Native red-gold hardcover book & cream parchment pages (identical to GuestbookScreen)
        GuestbookUiAtlas.drawBookCover(gui, GuestbookWood.OAK, bl, bt);
        GuestbookUiAtlas.drawBookPages(gui, bl, bt);

        // 2. Single active bookmark tab on top of the book (no separate dark top bar)
        int tabX = bl + 26;
        int tabY = bt - 16;
        int tabW = 62;
        GuestbookUiAtlas.drawBookmarkTab(
                gui, tabX, tabY, tabW, GuestbookUiAtlas.TAB_H, true, false);
        drawCenteredTrimmed(
                gui, "照片确认", tabX + tabW / 2, tabY + 5, tabW - 8, GuestbookUiAtlas.INK_TITLE);

        // 3. Compact 8:5 photo mat & bilinear 1280x800 preview
        Box mat = layout.photoMat();
        Box photo = layout.photo();
        GuestbookUiAtlas.drawNoteCard(gui, mat.x(), mat.y(), mat.width(), mat.height(), false);
        gui.fill(photo.x() - 1, photo.y() - 1, photo.right() + 1, photo.bottom() + 1, 0xFFCBB48E);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        gui.blit(
                PREVIEW_TEX_ID,
                photo.x(),
                photo.y(),
                photo.width(),
                photo.height(),
                0f,
                0f,
                LandmarkPhotoSpec.TARGET_WIDTH,
                LandmarkPhotoSpec.TARGET_HEIGHT,
                LandmarkPhotoSpec.TARGET_WIDTH,
                LandmarkPhotoSpec.TARGET_HEIGHT);

        // Brief warm-cream shutter flash strictly inside the photo aperture
        float flashAlpha = LandmarkCameraGeometry.shutterFlashAlpha(nowNs - shutterAtNs, reduced);
        if (flashAlpha > 0.01f) {
            int a = Math.min(255, Math.max(0, Math.round(flashAlpha * 255f)));
            gui.fill(photo.x(), photo.y(), photo.right(), photo.bottom(), (a << 24) | 0xFFFBF3E4);
        }

        // 4. Caption & status strip beneath the photo (origin desk + 8:5 spec + status/progress)
        Box cap = layout.caption();
        String deskTitle = trimToWidth(LandmarkCameraArt.desk(ticket.deskTitle()), 138);
        gui.drawString(
                font, deskTitle, cap.x() + 2, cap.y() + 1, GuestbookUiAtlas.INK_TITLE, false);
        String specText = "8:5 · 1280×800";
        gui.drawString(
                font,
                specText,
                cap.right() - font.width(specText) - 2,
                cap.y() + 1,
                GuestbookUiAtlas.INK_MUTED,
                false);
        gui.fill(
                cap.x() + 2,
                cap.y() + 11,
                cap.right() - 2,
                cap.y() + 12,
                GuestbookUiAtlas.PAPER_RULE_LINE);

        int statusColor =
                statusError
                        ? GuestbookUiAtlas.INK_ACCENT
                        : (busy ? GuestbookUiAtlas.INK_WARNING : GuestbookUiAtlas.INK_BODY);
        drawWrappedLines(
                gui, statusText, cap.x() + 2, cap.y() + 15, cap.width() - 4, 2, statusColor);

        if (busy) {
            int barX = cap.x() + 2;
            int barY = cap.bottom() - 8;
            int barW = cap.width() - 4;
            int barH = 4;
            gui.fill(barX, barY, barX + barW, barY + barH, 0xFFD9C7A7);
            int fillW =
                    progress >= 0f
                            ? Math.max(4, Math.round(barW * Math.min(1f, progress)))
                            : Math.max(
                                    18, (int) (((System.currentTimeMillis() / 12L) % (barW - 18))));
            int fillStart =
                    progress >= 0f
                            ? barX
                            : barX
                                    + (int)
                                            (((System.currentTimeMillis() / 12L)
                                                    % Math.max(1, barW - 24)));
            int fillEnd =
                    progress >= 0f
                            ? Math.min(barX + barW, barX + fillW)
                            : Math.min(barX + barW, fillStart + 24);
            gui.fill(fillStart, barY, fillEnd, barY + barH, GuestbookUiAtlas.INK_ACCENT);
        }

        // 5. Right column header + '?' native help button
        Box guideBox = layout.guideCard();
        gui.drawString(font, "留影确认", guideBox.x() + 1, bt + 18, GuestbookUiAtlas.INK_TITLE, false);
        Box helpBtn = layout.helpBtn();
        if (!ticketInvalidated && !busy) {
            boolean helpHover = helpBtn.contains(localMouseX, localMouseY) || helpActive;
            GuestbookUiAtlas.drawMiniActionBg(gui, helpBtn.x(), helpBtn.y(), helpHover);
            drawCenteredTrimmed(
                    gui,
                    "?",
                    helpBtn.x() + helpBtn.width() / 2,
                    helpBtn.y() + 3,
                    helpBtn.width(),
                    helpActive ? GuestbookUiAtlas.INK_ACCENT : GuestbookUiAtlas.INK_TITLE);
        }

        // 6. Middle right-column area: compact native parchment guide card OR calm summary card
        if (helpActive || inviteVisible) {
            GuestbookUiAtlas.drawNoteCard(
                    gui, guideBox.x(), guideBox.y(), guideBox.width(), guideBox.height(), true);
            String title = inviteVisible ? "拍照小提示" : LandmarkGuideState.cameraReviewHelpTitle();
            gui.drawString(
                    font,
                    trimToWidth(title, guideBox.width() - 22),
                    guideBox.x() + 6,
                    guideBox.y() + 5,
                    GuestbookUiAtlas.INK_TITLE,
                    false);

            Box gc = layout.guideClose();
            boolean closeHover = gc.contains(localMouseX, localMouseY);
            drawCenteredTrimmed(
                    gui,
                    "×",
                    gc.x() + gc.width() / 2,
                    gc.y() + 1,
                    gc.width(),
                    closeHover ? GuestbookUiAtlas.INK_ACCENT : GuestbookUiAtlas.INK_MUTED);

            String body =
                    inviteVisible
                            ? "确认才会上传并留档；不满意可按 R 原地重拍。"
                            : LandmarkGuideState.cameraReviewHelpBody();
            drawWrappedLines(
                    gui,
                    body,
                    guideBox.x() + 6,
                    guideBox.y() + 17,
                    guideBox.width() - 12,
                    5,
                    GuestbookUiAtlas.INK_BODY);

            Box gp = layout.guidePrimary();
            Box gs = layout.guideSkip();
            drawNativeButton(
                    gui,
                    gp,
                    GuestbookUiAtlas.ButtonVariant.PRIMARY,
                    true,
                    gp.contains(localMouseX, localMouseY),
                    false,
                    inviteVisible ? "看说明" : "知道了");
            drawNativeButton(
                    gui,
                    gs,
                    GuestbookUiAtlas.ButtonVariant.SECONDARY,
                    true,
                    gs.contains(localMouseX, localMouseY),
                    false,
                    "跳过");
        } else {
            GuestbookUiAtlas.drawNoteCard(
                    gui, guideBox.x(), guideBox.y(), guideBox.width(), guideBox.height(), false);
            String stampId =
                    LandmarkOwnerSession.draftFor(ticket.pos()).map(d -> d.stamp).orElse("snow");
            gui.drawString(
                    font,
                    "风物印章：" + stampDisplayName(stampId),
                    guideBox.x() + 6,
                    guideBox.y() + 7,
                    GuestbookUiAtlas.INK_TITLE,
                    false);
            gui.fill(
                    guideBox.x() + 6,
                    guideBox.y() + 19,
                    guideBox.right() - 6,
                    guideBox.y() + 20,
                    GuestbookUiAtlas.PAPER_RULE_LINE);
            String summary =
                    ticketInvalidated
                            ? "本次取景凭据已失效，请退出后回原台重新发起拍照。"
                            : "· 远距离也可直绑原台\n· 仅确认后才存入相册\n· 按 R 可原地重拍";
            drawWrappedLines(
                    gui,
                    summary,
                    guideBox.x() + 6,
                    guideBox.y() + 25,
                    guideBox.width() - 12,
                    6,
                    ticketInvalidated ? GuestbookUiAtlas.INK_ACCENT : GuestbookUiAtlas.INK_MUTED);
        }

        // 7. Compact right-column action buttons (native crimson-gold PRIMARY + parchment
        // SECONDARY)
        boolean canConfirm = !busy && !ticketInvalidated;
        boolean canRetake = !busy && !ticketInvalidated;
        String confirmLabel =
                busy
                        ? "正在上传…"
                        : (statusError && cachedEncoded != null && cachedEncoded.ok()
                                ? "重试绑定 [Enter]"
                                : "确认使用 [Enter]");
        String discardLabel = busy ? "取消退出 [Esc]" : "放弃 [Esc]";

        drawActionButton(
                gui,
                layout.confirmBtn(),
                2,
                GuestbookUiAtlas.ButtonVariant.PRIMARY,
                canConfirm,
                confirmLabel,
                localMouseX,
                localMouseY);
        drawActionButton(
                gui,
                layout.retakeBtn(),
                1,
                GuestbookUiAtlas.ButtonVariant.SECONDARY,
                canRetake,
                "原地重拍 [R]",
                localMouseX,
                localMouseY);
        drawActionButton(
                gui,
                layout.discardBtn(),
                0,
                GuestbookUiAtlas.ButtonVariant.SECONDARY,
                true,
                discardLabel,
                localMouseX,
                localMouseY);

        // 8. Top-right gold clasp close button (same position & atlas as GuestbookScreen)
        Box closeBox = layout.closeBtn();
        GuestbookUiAtlas.ControlState closeState =
                pressedClose
                        ? GuestbookUiAtlas.ControlState.PRESSED
                        : (closeBox.contains(localMouseX, localMouseY)
                                ? GuestbookUiAtlas.ControlState.HOVER
                                : GuestbookUiAtlas.ControlState.NORMAL);
        GuestbookUiAtlas.drawCloseButton(gui, closeBox.x(), closeBox.y(), closeState);

        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        gui.pose().popPose();
    }

    private void drawActionButton(
            GuiGraphics g,
            Box box,
            int choiceId,
            GuestbookUiAtlas.ButtonVariant variant,
            boolean enabled,
            String label,
            int localMouseX,
            int localMouseY) {
        boolean hovered =
                enabled && (box.contains(localMouseX, localMouseY) || keyboardIndex == choiceId);
        boolean pressed = enabled && pressedChoice == choiceId && hovered;
        drawNativeButton(g, box, variant, enabled, hovered, pressed, label);
        if (enabled && keyboardIndex == choiceId) {
            g.fill(box.x() - 1, box.y() - 1, box.right() + 1, box.y(), GuestbookUiAtlas.INK_GOLD);
            g.fill(
                    box.x() - 1,
                    box.bottom(),
                    box.right() + 1,
                    box.bottom() + 1,
                    GuestbookUiAtlas.INK_GOLD);
            g.fill(box.x() - 1, box.y(), box.x(), box.bottom(), GuestbookUiAtlas.INK_GOLD);
            g.fill(box.right(), box.y(), box.right() + 1, box.bottom(), GuestbookUiAtlas.INK_GOLD);
        }
    }

    private void drawNativeButton(
            GuiGraphics g,
            Box box,
            GuestbookUiAtlas.ButtonVariant variant,
            boolean enabled,
            boolean hovered,
            boolean pressed,
            String label) {
        GuestbookUiAtlas.ControlState state =
                !enabled
                        ? GuestbookUiAtlas.ControlState.DISABLED
                        : pressed
                                ? GuestbookUiAtlas.ControlState.PRESSED
                                : hovered
                                        ? GuestbookUiAtlas.ControlState.HOVER
                                        : GuestbookUiAtlas.ControlState.NORMAL;
        GuestbookUiAtlas.drawButton(g, box.x(), box.y(), box.width(), box.height(), variant, state);
        int textColor =
                variant == GuestbookUiAtlas.ButtonVariant.PRIMARY
                        ? (enabled
                                ? GuestbookUiAtlas.INK_ON_PRIMARY
                                : GuestbookUiAtlas.INK_ON_PRIMARY_DISABLED)
                        : (enabled ? GuestbookUiAtlas.INK_TITLE : GuestbookUiAtlas.INK_PLACEHOLDER);
        int textY = box.y() + (box.height() - 8) / 2 + (pressed ? 1 : 0);
        drawCenteredTrimmed(g, label, box.x() + box.width() / 2, textY, box.width() - 8, textColor);
    }

    private void drawCenteredTrimmed(
            GuiGraphics g, String text, int centerX, int y, int maxW, int color) {
        String s = trimToWidth(text, maxW);
        int w = font.width(s);
        g.drawString(font, s, centerX - w / 2, y, color, false);
    }

    private String trimToWidth(String text, int maxW) {
        if (text == null || maxW <= 0) return "";
        if (font.width(text) <= maxW) return text;
        int ellW = font.width("…");
        return font.plainSubstrByWidth(text, Math.max(0, maxW - ellW)) + "…";
    }

    private void drawWrappedLines(
            GuiGraphics g, String text, int x, int y, int maxW, int maxLines, int color) {
        if (text == null || text.isEmpty() || maxW <= 8) return;
        List<FormattedCharSequence> lines = font.split(Component.literal(text), maxW);
        int count = Math.min(maxLines, lines.size());
        for (int i = 0; i < count; i++) {
            g.drawString(font, lines.get(i), x, y + i * 10, color, false);
        }
    }

    private float reveal(long elapsed) {
        if (reduced) return 1;
        float x = Math.max(0, Math.min(1, elapsed / 200_000_000f));
        return 1 - (1 - x) * (1 - x) * (1 - x);
    }

    private boolean activate(int choice) {
        if (committed) return true;
        if (busy) {
            if (choice == 0) {
                triggerExitWhileBusy();
                return true;
            }
            return true;
        }
        if (ticketInvalidated) {
            if (choice == 0) {
                triggerDiscard();
                return true;
            }
            return true;
        }
        switch (choice) {
            case 0 -> triggerDiscard();
            case 1 -> triggerRetake();
            case 2 -> triggerConfirm();
            default -> {
                return false;
            }
        }
        return true;
    }

    private void playClickSound() {
        Minecraft.getInstance()
                .getSoundManager()
                .play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f));
    }

    @Override
    public void mouseMoved(double x, double y) {
        keyboardIndex = -1;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && !committed && width > 0 && height > 0) {
            NativeReviewLayout layout = layout();
            double lx = layout.frame().toLocalX(x);
            double ly = layout.frame().toLocalY(y);
            pressedChoice = -1;
            pressedClose = false;

            if (layout.closeBtn().contains(lx, ly)) {
                pressedClose = true;
                return true;
            }
            if (busy || ticketInvalidated) {
                if (layout.pickAction(lx, ly) == 0) pressedChoice = 0;
                return true;
            }
            if (layout.helpBtn().contains(lx, ly)) {
                keyboardIndex = -1;
                reviewGuide.toggleManual(true);
                playClickSound();
                return true;
            }
            long nowMs = System.currentTimeMillis();
            boolean helpActive = !busy && !ticketInvalidated && reviewGuide.isActive();
            boolean inviteVisible =
                    !busy
                            && !ticketInvalidated
                            && !statusError
                            && !helpActive
                            && reviewGuide.isInviteVisible(nowMs);
            if (helpActive || inviteVisible) {
                int hit = layout.pickGuide(lx, ly);
                if (hit == 0) {
                    if (inviteVisible) reviewGuide.openManual(true);
                    else reviewGuide.nextOrFinish(1);
                    playClickSound();
                    return true;
                }
                if (hit == 1) {
                    reviewGuide.skip();
                    playClickSound();
                    return true;
                }
                if (hit == 2) {
                    reviewGuide.dismissWithoutComplete();
                    playClickSound();
                    return true;
                }
            }
            pressedChoice = layout.pickAction(lx, ly);
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseReleased(x, y, button);
        NativeReviewLayout layout = layout();
        double lx = layout.frame().toLocalX(x);
        double ly = layout.frame().toLocalY(y);
        if (pressedClose) {
            pressedClose = false;
            if (layout.closeBtn().contains(lx, ly)) {
                playClickSound();
                activate(0);
            }
            return true;
        }
        int choice = pressedChoice;
        pressedChoice = -1;
        if (choice >= 0 && layout.pickAction(lx, ly) == choice) {
            playClickSound();
            activate(choice);
        }
        return true;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)
            shutterKeyHeld = false;
        if (keyCode == GLFW.GLFW_KEY_ENTER
                || keyCode == GLFW.GLFW_KEY_KP_ENTER
                || keyCode == GLFW.GLFW_KEY_SPACE
                || keyCode == GLFW.GLFW_KEY_SLASH) guideKeyDown = false;
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (shutterKeyHeld && (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER))
            return true;
        boolean confirmKey =
                keyCode == GLFW.GLFW_KEY_ENTER
                        || keyCode == GLFW.GLFW_KEY_KP_ENTER
                        || keyCode == GLFW.GLFW_KEY_SPACE;
        if ((confirmKey || keyCode == GLFW.GLFW_KEY_SLASH) && guideKeyDown) return true;
        if (confirmKey) guideKeyDown = true;
        if (busy) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                triggerExitWhileBusy();
            }
            return true;
        }
        if (ticketInvalidated) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE
                    || keyCode == GLFW.GLFW_KEY_ENTER
                    || keyCode == GLFW.GLFW_KEY_KP_ENTER
                    || keyCode == GLFW.GLFW_KEY_SPACE) {
                return activate(0);
            }
            return true;
        }
        if (reviewGuide.isActive() && confirmKey && keyboardIndex < 0) {
            reviewGuide.nextOrFinish(1);
            return true;
        }
        switch (keyCode) {
            case GLFW.GLFW_KEY_ESCAPE -> {
                if (reviewGuide.isActive()) {
                    reviewGuide.dismissWithoutComplete();
                    return true;
                }
                return activate(0);
            }
            case GLFW.GLFW_KEY_R -> {
                return activate(1);
            }
            case GLFW.GLFW_KEY_SLASH -> {
                if ((modifiers & GLFW.GLFW_MOD_SHIFT) != 0) {
                    guideKeyDown = true;
                    keyboardIndex = -1;
                    reviewGuide.toggleManual(true);
                    return true;
                }
                return false;
            }
            case GLFW.GLFW_KEY_TAB,
                    GLFW.GLFW_KEY_LEFT,
                    GLFW.GLFW_KEY_RIGHT,
                    GLFW.GLFW_KEY_UP,
                    GLFW.GLFW_KEY_DOWN -> {
                boolean up =
                        keyCode == GLFW.GLFW_KEY_LEFT
                                || keyCode == GLFW.GLFW_KEY_UP
                                || (keyCode == GLFW.GLFW_KEY_TAB
                                        && (modifiers & GLFW.GLFW_MOD_SHIFT) != 0);
                // Top-to-bottom visual order in right column: confirm(2) -> retake(1) -> discard(0)
                keyboardIndex =
                        keyboardIndex < 0
                                ? (up ? 0 : 2)
                                : Math.floorMod(keyboardIndex + (up ? 1 : -1), 3);
                return true;
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                return activate(keyboardIndex < 0 ? 2 : keyboardIndex);
            }
            case GLFW.GLFW_KEY_SPACE -> {
                return keyboardIndex < 0 || activate(keyboardIndex);
            }
            default -> {
                return super.keyPressed(keyCode, scanCode, modifiers);
            }
        }
    }

    private void triggerRetake() {
        if (ticketInvalidated) {
            return;
        }
        releaseResources();
        LandmarkCameraController.retakeInPlace(ticket);
    }

    private void triggerDiscard() {
        encodeCanceled.set(true);
        releaseResources();
        LandmarkCameraController.discardAndExit(ticket);
    }

    private void triggerExitWhileBusy() {
        encodeCanceled.set(true);
        busy = false;
        Minecraft mc = Minecraft.getInstance();
        if (!uploading) {
            if (savedToAlbum.get()) CameraNotice.info("已取消上传，照片已留在本地相册。");
            releaseResources();
            LandmarkCameraController.discardAndExit(ticket);
            return;
        }
        uploading = false;
        CameraBridgeState.CancelDecision decision =
                LandmarkCameraClientBridge.cancelOrDetachUpload(ticket.ticketId());
        if (decision == CameraBridgeState.CancelDecision.DETACH_PENDING_COMMIT) {
            if (mc != null && mc.player != null) {
                CameraNotice.info("已退出预览，原台确认结果将稍后提示。");
            }
            releaseResources();
            LandmarkCameraController.closeReviewWithoutCancel();
        } else if (decision == CameraBridgeState.CancelDecision.CANCEL_BEFORE_COMMIT) {
            if (mc != null && mc.player != null) {
                String msg = savedToAlbum.get() ? "已取消上传，照片已保留在本地相册。" : "已取消本次上传。";
                CameraNotice.info(msg);
            }
            releaseResources();
            LandmarkCameraController.closeReviewWithoutCancel();
        } else {
            releaseResources();
            LandmarkCameraController.discardAndExit(ticket);
        }
    }

    private static Path resolveScopedAlbumDir(Minecraft mc) {
        Path gameDir = mc.gameDirectory.toPath();
        if (mc.getSingleplayerServer() != null) {
            Path worldRoot =
                    mc.getSingleplayerServer()
                            .getWorldPath(LevelResource.ROOT)
                            .toAbsolutePath()
                            .normalize();
            return LandmarkLocalAlbum.resolveScopedAlbumDir(
                    gameDir, LandmarkLocalAlbum.SCOPE_SINGLEPLAYER, worldRoot.toString());
        }
        if (mc.getCurrentServer() != null
                && mc.getCurrentServer().ip != null
                && !mc.getCurrentServer().ip.isBlank()) {
            return LandmarkLocalAlbum.resolveScopedAlbumDir(
                    gameDir, LandmarkLocalAlbum.SCOPE_MULTIPLAYER, mc.getCurrentServer().ip);
        }
        if (mc.getConnection() != null
                && mc.getConnection().getConnection() != null
                && mc.getConnection().getConnection().getRemoteAddress() != null) {
            return LandmarkLocalAlbum.resolveScopedAlbumDir(
                    gameDir,
                    LandmarkLocalAlbum.SCOPE_MULTIPLAYER,
                    mc.getConnection().getConnection().getRemoteAddress().toString());
        }
        return LandmarkLocalAlbum.resolveScopedAlbumDir(
                gameDir, LandmarkLocalAlbum.SCOPE_LOCAL, "");
    }

    private void triggerConfirm() {
        if (busy || committed || ticketInvalidated) {
            return;
        }
        if (connectionEpoch != LandmarkCameraClientBridge.connectionEpoch()) {
            onUploadFailed("DISCONNECTED", LandmarkCameraClientBridge.humanError("DISCONNECTED"));
            return;
        }
        busy = true;
        progress = -1;
        reviewGuide.dismissWithoutComplete();
        statusError = false;
        encodeCanceled.set(false);
        if (cachedEncoded != null && cachedEncoded.ok()) {
            uploading = true;
            statusText = "正在重试绑定到原台…";
            LandmarkCameraClientBridge.startUpload(ticket, cachedEncoded, connectionEpoch, this);
            return;
        }
        BufferedImage snapshot = this.scaledPreviewRgb;
        if (snapshot == null) {
            busy = false;
            statusError = true;
            statusText = "预览图已失效，请原地重拍。";
            return;
        }
        Path scopedAlbumDir = resolveScopedAlbumDir(Minecraft.getInstance());
        statusText = "正在编码 1280×800 高品质照片…";
        CompletableFuture.supplyAsync(
                        () -> {
                            LandmarkPhotoCodec.EncodeResult encoded =
                                    LandmarkPhotoCodec.encodeScaledRgb(
                                            snapshot, sourceCropW, sourceCropH);
                            if (encoded.ok() && !encodeCanceled.get()) {
                                boolean saved =
                                        new LandmarkLocalAlbum(scopedAlbumDir)
                                                .saveConfirmed(
                                                        encoded.sha256(),
                                                        encoded.mime(),
                                                        encoded.bytes())
                                                .isPresent();
                                if (saved) {
                                    savedToAlbum.set(true);
                                }
                            }
                            return encoded;
                        })
                .whenComplete(
                        (encoded, failure) ->
                                Minecraft.getInstance()
                                        .execute(
                                                () -> {
                                                    if (encodeCanceled.get()
                                                            || connectionEpoch
                                                                    != LandmarkCameraClientBridge
                                                                            .connectionEpoch()
                                                            || Minecraft.getInstance().screen
                                                                    != this) {
                                                        return;
                                                    }
                                                    if (failure != null
                                                            || encoded == null
                                                            || !encoded.ok()) {
                                                        busy = false;
                                                        statusError = true;
                                                        String code =
                                                                encoded != null
                                                                        ? encoded.errorCode()
                                                                        : "ENCODE_FAILED";
                                                        statusText =
                                                                LandmarkCameraClientBridge
                                                                        .humanError(code);
                                                        return;
                                                    }
                                                    // Keep encoded bytes for retry; release raw
                                                    // RGB.
                                                    this.cachedEncoded = encoded;
                                                    if (this.scaledPreviewRgb != null) {
                                                        this.scaledPreviewRgb.flush();
                                                        this.scaledPreviewRgb = null;
                                                    }
                                                    this.uploading = true;
                                                    statusText =
                                                            savedToAlbum.get()
                                                                    ? "已存入本地相册，正在绑定到原台…"
                                                                    : "本地相册未写入，正在直接绑定到原台…";
                                                    LandmarkCameraClientBridge.startUpload(
                                                            ticket, encoded, connectionEpoch, this);
                                                }));
    }

    @Override
    public void onUploadProgress(int sentChunks, int totalChunks) {
        statusError = false;
        progress = Math.max(0, Math.min(1, (float) sentChunks / Math.max(1, totalChunks)));
        statusText =
                (savedToAlbum.get() ? "正在绑定到原台… (" : "本地相册未写入，正在绑定到原台… (")
                        + sentChunks
                        + "/"
                        + Math.max(1, totalChunks)
                        + ")";
    }

    @Override
    public void onUploadCommitted(String sha256) {
        busy = false;
        uploading = false;
        committed = true;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            CameraNotice.saved(
                    LandmarkCameraClientBridge.commitFeedbackMessage(ticket.deskId())
                            + (savedToAlbum.get() ? "" : "（本地相册未写入）"));
        }
        releaseResources();
        LandmarkCameraController.finishAfterCommit();
    }

    @Override
    public void onUploadFailed(String errorCode, String humanMessage) {
        // Keep preview open so the player can retry retryable errors or read terminal errors.
        busy = false;
        uploading = false;
        statusError = true;
        pressedChoice = -1;
        if (LandmarkCameraClientBridge.isTerminalTicketError(errorCode)) {
            ticketInvalidated = true;
            cachedEncoded = null;
            keyboardIndex = 0;
            statusText = savedToAlbum.get() ? humanMessage + "（这张已留在本地相册）" : humanMessage;
        } else {
            statusText =
                    "TIMEOUT".equals(errorCode) && savedToAlbum.get()
                            ? humanMessage + "（这张已留在本地相册）"
                            : humanMessage;
        }
    }

    @Override
    public void removed() {
        encodeCanceled.set(true);
        LandmarkCameraController.reviewRemoved(ticket);
        releaseResources();
        super.removed();
    }

    private void releaseResources() {
        if (previewTexture != null) {
            Minecraft.getInstance().getTextureManager().release(PREVIEW_TEX_ID);
            previewTexture = null;
        }
        if (scaledPreviewRgb != null) {
            scaledPreviewRgb.flush();
            scaledPreviewRgb = null;
        }
        cachedEncoded = null;
    }
}
