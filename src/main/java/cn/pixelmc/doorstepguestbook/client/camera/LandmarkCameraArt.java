package cn.pixelmc.doorstepguestbook.client.camera;

import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Frame;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Proof;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSpec;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.function.Consumer;

/**
 * The same transparent vector plates are baked for the game and the offscreen tests. The photograph
 * is never painted into a plate. The upload path sees only the clean sensor crop.
 */
public final class LandmarkCameraArt {
    private LandmarkCameraArt() {}

    public static String desk(String text) {
        return text == null || text.isBlank()
                ? "门前来客台"
                : text.strip().replace('\n', ' ').replace('\r', ' ');
    }

    public static BufferedImage layer(int w, int h, Consumer<Graphics2D> draw) {
        double sc = Math.min(1d, Math.min(2560d / w, 1600d / h));
        int aw = Math.max(1, (int) Math.round(w * sc)), ah = Math.max(1, (int) Math.round(h * sc));
        BufferedImage out = new BufferedImage(aw, ah, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.scale((double) aw / w, (double) ah / h);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(
                    RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(
                    RenderingHints.KEY_FRACTIONALMETRICS,
                    RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            draw.accept(g);
        } finally {
            g.dispose();
        }
        return out;
    }

    /** Compose the same independent plates as the game, for the offscreen checks. */
    public static BufferedImage finder(Frame f, String name, String position, boolean locked) {
        return finder(f, name, position, locked, false);
    }

    public static BufferedImage finder(
            Frame f, String name, String position, boolean locked, boolean showHint) {
        return CameraInstruments.finder(f, name, position, locked, showHint);
    }

    public static BufferedImage grid(Frame f) {
        return CameraInstruments.grid(f);
    }

    public static BufferedImage proof(Proof p, String name, boolean dark) {
        return proof(p, name, dark, false, false);
    }

    public static BufferedImage proof(
            Proof p, String name, boolean dark, boolean hover, boolean helpActive) {
        return CameraPrint.preview(p, name, dark, hover, helpActive);
    }

    public static BufferedImage reviewGuideOverlay(
            Proof p, boolean dark, boolean inviteOnly, int hoverBtn) {
        return CameraPrint.guide(p, dark, inviteOnly, hoverBtn);
    }

    public static BufferedImage controls(
            Proof p, boolean dark, String status, boolean error, boolean busy, int hover) {
        return controls(p, dark, status, error, busy, false, hover);
    }

    public static BufferedImage controls(
            Proof p,
            boolean dark,
            String status,
            boolean error,
            boolean busy,
            boolean invalid,
            int hover) {
        return CameraPrint.controls(p, dark, status, error, busy, invalid, hover, -1);
    }

    @FunctionalInterface
    public interface Sensor {
        int abgr(int x, int y);
    }

    public static int swapRedBlue(int pixel) {
        return (pixel & 0xff00ff00) | ((pixel & 255) << 16) | ((pixel >>> 16) & 255);
    }

    /** Source coordinates are the exact sensor window rendered above. One bicubic pass. */
    public static BufferedImage capture(Frame f, Sensor pixels) {
        BufferedImage crop = new BufferedImage(f.width(), f.height(), BufferedImage.TYPE_INT_RGB);
        int[] row = ((DataBufferInt) crop.getRaster().getDataBuffer()).getData();
        int i = 0;
        for (int y = f.y(); y < f.bottom(); y++)
            for (int x = f.x(); x < f.right(); x++) row[i++] = swapRedBlue(pixels.abgr(x, y));
        if (f.width() == LandmarkPhotoSpec.TARGET_WIDTH
                && f.height() == LandmarkPhotoSpec.TARGET_HEIGHT) return crop;
        BufferedImage out =
                new BufferedImage(
                        LandmarkPhotoSpec.TARGET_WIDTH,
                        LandmarkPhotoSpec.TARGET_HEIGHT,
                        BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(crop, 0, 0, out.getWidth(), out.getHeight(), null);
        } finally {
            g.dispose();
            crop.flush();
        }
        return out;
    }
}
