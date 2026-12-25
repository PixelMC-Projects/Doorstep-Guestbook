package cn.pixelmc.doorstepguestbook.client.camera;

import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraClientBridge.ActiveTicket;

import net.minecraft.client.gui.GuiGraphics;

import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Box;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Frame;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraOverlay.Cuts;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraOverlay.Strips;

import java.util.UUID;

/** Camera overlay backed by anti-aliased, transparent plates independent of Minecraft GUI scale. */
public final class LandmarkCameraHud {
    private static final Strips FRAME = new Strips("finder", 5);
    private static final LandmarkCameraOverlay HORIZONTAL = new LandmarkCameraOverlay("rule_h"),
            VERTICAL = new LandmarkCameraOverlay("rule_v"),
            HINT = new LandmarkCameraOverlay("finder_hint"),
            TOGGLE = new LandmarkCameraOverlay("grid_mode");
    private static Key wanted;
    private static Frame frame;
    private static Box hint, switcher;
    private static long visibleAt, gridAt;
    private static boolean lastLock;
    private static float startGrid, lastGrid;

    private record Key(int w, int h, UUID ticket) {}

    private record Switch(Key base, boolean locked) {}

    private LandmarkCameraHud() {}

    static void prepare(ActiveTicket ticket, int w, int h) {
        if (w < 8 || h < 5) return;
        if (wanted != null
                && wanted.w == w
                && wanted.h == h
                && wanted.ticket.equals(ticket.ticketId())) return;
        wanted = new Key(w, h, ticket.ticketId());
        Frame f = LandmarkCameraGeometry.computeViewfinder(w, h);
        frame = f;
        hint = CameraInstruments.hintBox(f);
        switcher = CameraInstruments.switchBox(f);
        visibleAt = gridAt = 0;
        String name = ticket.deskTitle(), pos = ticket.pos().toShortString();
        FRAME.prepare(
                wanted,
                () ->
                        new Cuts(
                                CameraInstruments.base(f, name, pos),
                                new Box(0, 0, w, h),
                                LandmarkCameraGeometry.sensorTrim(f)));
        LandmarkPhotoReviewScreen.prepare(ticket, w, h);
    }

    public static void release() {
        FRAME.close();
        HORIZONTAL.close();
        VERTICAL.close();
        HINT.close();
        TOGGLE.close();
        wanted = null;
        frame = null;
        hint = switcher = null;
        visibleAt = gridAt = 0;
        lastGrid = startGrid = 0;
        lastLock = false;
    }

    private static float ease(long delta, int millis, boolean reduced) {
        if (reduced) return 1;
        float t = Math.max(0, Math.min(1, delta / (millis * 1_000_000f)));
        return 1 - (1 - t) * (1 - t) * (1 - t);
    }

    static boolean render(
            GuiGraphics gui,
            ActiveTicket ticket,
            int w,
            int h,
            boolean locked,
            float thirdsAlpha,
            boolean showHint,
            boolean reduced,
            long hintLeft) {
        if (w < 8 || h < 5) return false;
        prepare(ticket, w, h);
        if (!FRAME.ready(wanted)) return false;
        long now = System.nanoTime();
        if (visibleAt == 0) visibleAt = now;
        float alpha = ease(now - visibleAt, 205, reduced);
        TOGGLE.refresh(
                new Switch(wanted, locked), () -> CameraInstruments.gridSwitch(frame, locked));
        if (showHint) HINT.refresh(wanted, () -> CameraInstruments.hint(frame));
        else HINT.close();
        if (locked != lastLock) {
            lastLock = locked;
            gridAt = now;
            startGrid = lastGrid;
        }
        float grid =
                thirdsAlpha + (startGrid - thirdsAlpha) * (1 - ease(now - gridAt, 135, reduced));
        lastGrid = grid;
        if (grid > 0) {
            // Stretch two tiny anti-aliased rule profiles. No framebuffer-sized grid texture.
            HORIZONTAL.refresh(Boolean.TRUE, () -> CameraInstruments.ruleStrip(false));
            VERTICAL.refresh(Boolean.TRUE, () -> CameraInstruments.ruleStrip(true));
        }
        LandmarkCameraOverlay.begin(gui, w, h);
        try {
            FRAME.draw(gui, alpha);
            if (grid > 0)
                for (int n = 1; n < 3; n++) {
                    VERTICAL.draw(
                            gui,
                            frame.x() + Math.round(n * frame.width() / 3f) - 2,
                            frame.y(),
                            5,
                            frame.height(),
                            grid * alpha);
                    HORIZONTAL.draw(
                            gui,
                            frame.x(),
                            frame.y() + Math.round(n * frame.height() / 3f) - 2,
                            frame.width(),
                            5,
                            grid * alpha);
                }
            TOGGLE.draw(gui, switcher, alpha);
            if (showHint) {
                float opacity =
                        ease(now - visibleAt - 120_000_000L, 200, reduced)
                                * ease(hintLeft * 1_000_000L, 220, reduced);
                HINT.draw(gui, hint, opacity);
            }
        } finally {
            LandmarkCameraOverlay.end(gui);
        }
        return true;
    }

    // Optional peer. Standalone guestbooks keep the same frame without requiring the Hub on the
    // classpath.
    static boolean preference(String method, boolean fallback) {
        try {
            Class<?> api =
                    Class.forName(
                            "com.pixelmc.hub.client.ClientBootstrap",
                            false,
                            LandmarkCameraHud.class.getClassLoader());
            return (boolean) api.getMethod(method).invoke(null);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return fallback;
        }
    }
}
