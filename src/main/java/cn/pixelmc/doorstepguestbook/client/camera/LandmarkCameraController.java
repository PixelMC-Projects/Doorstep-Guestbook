package cn.pixelmc.doorstepguestbook.client.camera;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraClientBridge.ActiveTicket;
import cn.pixelmc.doorstepguestbook.client.guide.DoorstepGuideBridge;
import cn.pixelmc.doorstepguestbook.client.guide.LandmarkGuideState;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderHighlightEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import org.lwjgl.glfw.GLFW;

import java.util.concurrent.CompletableFuture;

/**
 * In-world remote camera controller modeled after WenZhou's WzWorldPicker input/render lifecycle.
 *
 * <p>Allows unlimited distance from the origin guestbook desk, suppresses vanilla
 * HUD/hand/crosshair and block highlights, captures a completely clean 8:5 centered frame (zero HUD
 * artifacts), and immediately opens {@link LandmarkPhotoReviewScreen} for retake/discard/confirm.
 */
@Mod.EventBusSubscriber(modid = DoorstepGuestbookMod.MOD_ID, value = Dist.CLIENT)
public final class LandmarkCameraController {
    private enum Phase {
        INACTIVE,
        AIMING,
        CAPTURING_CLEAN_FRAME,
        DEVELOPING,
        REVIEWING
    }

    private static Phase phase = Phase.INACTIVE;
    private static ActiveTicket activeTicket;
    private static boolean thirdsLocked, hadFocus;
    private static float lastYaw;
    private static float lastPitch;
    private static long lastMoveMs;
    private static int renderedWidth, renderedHeight;
    private static boolean reduced, hiddenBefore;
    private static final CameraKeys KEYS = new CameraKeys();
    private static final KeyMapping[] movement = new KeyMapping[7];
    private static long generation, hintUntil;
    private static final LandmarkGuideState VIEWFINDER_GUIDE =
            new LandmarkGuideState(LandmarkGuideState.TOPIC_CAMERA);

    private LandmarkCameraController() {}

    public static boolean isActive() {
        return phase != Phase.INACTIVE;
    }

    public static boolean enter(ActiveTicket ticket) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || ticket == null || mc.screen != null) {
            return false;
        }
        if (activeTicket != null) abortAll();
        generation++;
        activeTicket = ticket;
        hiddenBefore = mc.options.hideGui;
        var keys = mc.options;
        movement[0] = keys.keyUp;
        movement[1] = keys.keyDown;
        movement[2] = keys.keyLeft;
        movement[3] = keys.keyRight;
        movement[4] = keys.keyJump;
        movement[5] = keys.keyShift;
        movement[6] = keys.keySprint;
        clearShortcuts(mc);
        hadFocus = mc.isWindowActive();
        mc.options.hideGui = false;
        reduced = DoorstepGuideBridge.reducedMotion();
        phase = Phase.AIMING;
        thirdsLocked = false;
        lastYaw = mc.player.getYRot();
        lastPitch = mc.player.getXRot();
        lastMoveMs = System.currentTimeMillis();
        VIEWFINDER_GUIDE.resetSession();
        VIEWFINDER_GUIDE.maybeOffer(true, lastMoveMs);
        hintUntil = lastMoveMs + LandmarkGuideState.INVITE_DURATION_MS;
        var initial = mc.getMainRenderTarget();
        LandmarkCameraHud.prepare(ticket, initial.width, initial.height);
        renderedWidth = renderedHeight = 0;
        return true;
    }

    static void retakeInPlace(ActiveTicket ticket) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || ticket == null) {
            abortAll();
            return;
        }
        renderedWidth = renderedHeight = 0;
        activeTicket = ticket;
        phase = Phase.AIMING;
        lastYaw = mc.player.getYRot();
        lastPitch = mc.player.getXRot();
        lastMoveMs = System.currentTimeMillis();
        mc.setScreen(null);
        clearShortcuts(mc);
        var target = mc.getMainRenderTarget();
        LandmarkCameraHud.prepare(ticket, target.width, target.height);
    }

    static void discardAndExit(ActiveTicket ticket) {
        if (ticket != null) {
            LandmarkCameraClientBridge.cancelTicket(ticket.ticketId());
        }
        resetView();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.screen instanceof LandmarkPhotoReviewScreen) {
            mc.setScreen(null);
        }
    }

    static void finishAfterCommit() {
        resetView();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.screen instanceof LandmarkPhotoReviewScreen) {
            mc.setScreen(null);
        }
    }

    /**
     * Closes the review screen and resets camera state without sending {@code
     * C2SUploadCancelPacket} (used either after cancel was already sent or when detaching an
     * in-flight commit).
     */
    static void closeReviewWithoutCancel() {
        resetView();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.screen instanceof LandmarkPhotoReviewScreen) {
            mc.setScreen(null);
        }
    }

    public static void abortAll() {
        if (activeTicket != null) {
            if (!LandmarkCameraClientBridge.detachUploadIfPendingCommit(activeTicket.ticketId())) {
                LandmarkCameraClientBridge.cancelTicket(activeTicket.ticketId());
            }
        }
        resetView();
    }

    private static void resetView() {
        Minecraft mc = Minecraft.getInstance();
        if (activeTicket != null && mc != null) mc.options.hideGui = hiddenBefore;
        generation++;
        phase = Phase.INACTIVE;
        activeTicket = null;
        java.util.Arrays.fill(movement, null);
        VIEWFINDER_GUIDE.resetSession();
        LandmarkCameraHud.release();
        LandmarkPhotoReviewScreen.clearPrepared();
    }

    static void reviewRemoved(ActiveTicket ticket) {
        if (phase == Phase.REVIEWING && ticket == activeTicket) {
            if (LandmarkCameraClientBridge.detachUploadIfPendingCommit(ticket.ticketId())) {
                resetView();
            } else {
                abortAll();
            }
        }
    }

    private static boolean inWorldViewfinder() {
        Minecraft mc = Minecraft.getInstance();
        return (phase == Phase.AIMING
                        || phase == Phase.CAPTURING_CLEAN_FRAME
                        || phase == Phase.DEVELOPING)
                && activeTicket != null
                && mc != null
                && mc.player != null
                && mc.screen == null
                && mc.getOverlay() == null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (phase == Phase.INACTIVE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || !mc.player.isAlive() || mc.level == null) {
            abortAll();
            return;
        }
        if (event.phase == TickEvent.Phase.START && inWorldViewfinder()) {
            // F1 must not disable the render callback that owns the shutter.
            mc.options.hideGui = false;
            // Keep cached clicks out after focus changes or vanilla polling held keys.
            if (hadFocus != mc.isWindowActive()) {
                hadFocus = mc.isWindowActive();
                if (hadFocus) clearShortcuts(mc);
                else KeyMapping.releaseAll();
            }
            return;
        }
        if (event.phase == TickEvent.Phase.END && phase == Phase.AIMING && activeTicket != null) {
            float yaw = mc.player.getYRot();
            float pitch = mc.player.getXRot();
            if (Math.abs(yaw - lastYaw) > 0.15f || Math.abs(pitch - lastPitch) > 0.15f) {
                lastYaw = yaw;
                lastPitch = pitch;
                lastMoveMs = System.currentTimeMillis();
            }
        }
    }

    private static void clearShortcuts(Minecraft mc) {
        outer:
        for (var mapping : mc.options.keyMappings) {
            for (var key : movement) if (key == mapping) continue outer;
            discardKey(mapping);
        }
    }

    private static void discardKey(KeyMapping key) {
        while (key.consumeClick()) {
            // Drain queued clicks so vanilla actions cannot fire while framing.
        }
        key.setDown(false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (!inWorldViewfinder()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (event.getNewScreen() instanceof PauseScreen
                && mc != null
                && mc.isWindowActive()
                && InputConstants.isKeyDown(mc.getWindow().getWindow(), GLFW.GLFW_KEY_ESCAPE)) {
            event.setCanceled(true);
            discardAndExit(activeTicket);
        } else if (event.getNewScreen() != null
                && !(event.getNewScreen() instanceof LandmarkPhotoReviewScreen)) {
            // Never cancel death, disconnect or another mod's mandatory screen.
            abortAll();
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onInteractionTriggered(InputEvent.InteractionKeyMappingTriggered event) {
        if (inWorldViewfinder()) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        if (inWorldViewfinder() || reviewingPhoto()) {
            event.setCanceled(true);
        }
    }

    private static boolean reviewingPhoto() {
        return phase == Phase.REVIEWING
                && Minecraft.getInstance().screen instanceof LandmarkPhotoReviewScreen;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        if (reviewingPhoto()) {
            if (event.getButton() != GLFW.GLFW_MOUSE_BUTTON_LEFT) event.setCanceled(true);
            return;
        }
        if (!inWorldViewfinder()) {
            return;
        }
        event.setCanceled(true);
        if (phase == Phase.AIMING
                && event.getAction() == GLFW.GLFW_PRESS
                && event.getButton() == GLFW.GLFW_MOUSE_BUTTON_LEFT) triggerShutter();
    }

    public static boolean routeKey(long window, int key, int scan, int action, int mods) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null || window != mc.getWindow().getWindow())
            return false;
        boolean framing = inWorldViewfinder();
        LandmarkPhotoReviewScreen review =
                phase == Phase.REVIEWING
                                && mc.getOverlay() == null
                                && mc.screen instanceof LandmarkPhotoReviewScreen screen
                        ? screen
                        : null;
        boolean move = false;
        if (framing)
            for (var mapping : movement) {
                if (mapping != null && mapping.matches(key, scan)) {
                    move = true;
                    break;
                }
            }
        switch (KEYS.route(key, action, framing, phase == Phase.AIMING, review != null, move)) {
            case PASS -> {
                return false;
            }
            case EXIT -> discardAndExit(activeTicket);
            case GRID -> thirdsLocked = !thirdsLocked;
            case SHUTTER -> triggerShutter();
            case REVIEW -> {
                if (action == GLFW.GLFW_RELEASE) review.keyReleased(key, scan, mods);
                else review.keyPressed(key, scan, mods);
            }
            case MOVE -> {
                for (var mapping : movement)
                    if (mapping != null && mapping.matches(key, scan))
                        mapping.setDown(action == GLFW.GLFW_PRESS);
            }
            case CONSUME -> {}
        }
        return true;
    }

    private static void triggerShutter() {
        if (phase != Phase.AIMING || activeTicket == null || renderedWidth == 0) {
            return;
        }
        phase = Phase.CAPTURING_CLEAN_FRAME;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager()
                    .play(SimpleSoundInstance.forUI(SoundEvents.SPYGLASS_USE, 1.35f, 0.55f));
        }
    }

    @SubscribeEvent
    public static void onRenderHand(RenderHandEvent event) {
        if (inWorldViewfinder()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRenderBlockHighlight(RenderHighlightEvent.Block event) {
        if (inWorldViewfinder()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRenderGuiPost(RenderGuiEvent.Post event) {
        CameraNotice.draw(event.getGuiGraphics());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRenderGuiPre(RenderGuiEvent.Pre event) {
        if (!inWorldViewfinder()) return;
        event.setCanceled(true);
        Minecraft mc = Minecraft.getInstance();
        var framebuffer = mc.getMainRenderTarget();
        int w = framebuffer.width, h = framebuffer.height;
        if (w < 8 || h < 5) return;
        if (phase == Phase.CAPTURING_CLEAN_FRAME) {
            // Rendering the camera at least once after resizing prevents a stale capture window.
            if (renderedWidth == w && renderedHeight == h) captureAndOpenReview(mc, activeTicket);
            else phase = Phase.AIMING;
        }

        long nowMs = System.currentTimeMillis();
        long sinceMove = nowMs - lastMoveMs;
        float grid = LandmarkCameraGeometry.thirdsOpacity(thirdsLocked, sinceMove, reduced);
        boolean showHint = VIEWFINDER_GUIDE.isInviteVisible(nowMs);
        // Only accept a shutter for a crop that has actually reached this viewport.
        try {
            boolean shown =
                    LandmarkCameraHud.render(
                            event.getGuiGraphics(),
                            activeTicket,
                            w,
                            h,
                            thirdsLocked,
                            grid,
                            showHint,
                            reduced,
                            Math.max(0, hintUntil - nowMs));
            renderedWidth = shown ? w : 0;
            renderedHeight = shown ? h : 0;
            CameraNotice.draw(event.getGuiGraphics());
        } catch (RuntimeException failure) {
            abortAll();
            CameraNotice.error("照片暂不可用，请回到来客台重新开启取景。");
        }
    }

    private record Exposure(java.awt.image.BufferedImage rgb, NativeImage preview)
            implements AutoCloseable {
        @Override
        public void close() {
            preview.close();
            rgb.flush();
        }
    }

    private static void captureAndOpenReview(Minecraft mc, ActiveTicket ticket) {
        phase = Phase.DEVELOPING;
        final long request = ++generation;
        // Only the GPU readback must run on the render thread. No HUD was submitted yet.
        final NativeImage fullFrame;
        try {
            fullFrame = Screenshot.takeScreenshot(mc.getMainRenderTarget());
        } catch (RuntimeException failure) {
            captureFailed(mc);
            return;
        }
        if (fullFrame == null) {
            captureFailed(mc);
            return;
        }
        if (fullFrame.getWidth() != renderedWidth || fullFrame.getHeight() != renderedHeight) {
            fullFrame.close();
            phase = Phase.AIMING;
            return;
        }
        var crop = LandmarkCameraGeometry.computeViewfinder(renderedWidth, renderedHeight);
        CompletableFuture.supplyAsync(
                        () -> {
                            try (fullFrame) {
                                var rgb = LandmarkCameraArt.capture(crop, fullFrame::getPixelRGBA);
                                // NativeImage is CPU storage only. The later DynamicTexture upload
                                // stays on the game thread.
                                try {
                                    return new Exposure(
                                            rgb, LandmarkCameraOverlay.nativeImage(rgb));
                                } catch (RuntimeException | Error problem) {
                                    rgb.flush();
                                    throw problem;
                                }
                            }
                        })
                .whenComplete(
                        (bitmap, error) ->
                                mc.execute(
                                        () -> {
                                            if (generation != request
                                                    || activeTicket != ticket
                                                    || phase != Phase.DEVELOPING) {
                                                if (bitmap != null) bitmap.close();
                                                return;
                                            }
                                            if (!inWorldViewfinder()) {
                                                if (bitmap != null) bitmap.close();
                                                if (mc.player == null) abortAll();
                                                else phase = Phase.AIMING;
                                                return;
                                            }
                                            if (error != null || bitmap == null) {
                                                captureFailed(mc);
                                                return;
                                            }
                                            LandmarkCameraHud.release();
                                            phase = Phase.REVIEWING;
                                            LandmarkPhotoReviewScreen proof =
                                                    new LandmarkPhotoReviewScreen(
                                                            ticket,
                                                            bitmap.preview(),
                                                            bitmap.rgb(),
                                                            crop.width(),
                                                            crop.height(),
                                                            System.nanoTime());
                                            mc.setScreen(proof);
                                            if (mc.screen != proof) proof.removed();
                                        }));
    }

    private static void captureFailed(Minecraft mc) {
        phase = Phase.AIMING;
        captureFailedMessage(mc);
    }

    private static void captureFailedMessage(Minecraft mc) {
        if (mc.player != null) CameraNotice.error("取景画面抓取失败，请再按一次快门。");
    }
}
