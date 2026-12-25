package cn.pixelmc.doorstepguestbook.client.camera;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Box;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Objects;
import java.util.function.Supplier;

/** Render thread only. Upload on content/viewport changes, never on animation frames. */
final class LandmarkCameraOverlay implements AutoCloseable {
    private final ResourceLocation id;
    private Object key;
    private DynamicTexture texture;
    private int texW, texH;

    LandmarkCameraOverlay(String name) {
        id = ResourceLocation.fromNamespaceAndPath("doorstepguestbook", "dynamic/camera/" + name);
    }

    void refresh(Object next, Supplier<BufferedImage> plate) {
        if (Objects.equals(key, next)) return;
        BufferedImage bitmap = plate.get();
        try {
            // Hover and progress changes can reuse the existing small texture.
            NativeImage pixels = texture == null ? null : texture.getPixels();
            if (pixels != null
                    && pixels.getWidth() == bitmap.getWidth()
                    && pixels.getHeight() == bitmap.getHeight()) {
                copy(bitmap, pixels, 0, 0);
                texture.upload();
                texture.setFilter(true, false);
                key = next;
            } else install(next, nativeImage(bitmap));
        } finally {
            bitmap.flush();
        }
    }

    private void install(Object next, NativeImage image) {
        if (texture != null && texW == image.getWidth() && texH == image.getHeight()) {
            // setPixels owns the new pixels and closes the previous NativeImage.
            texture.setPixels(image);
            texture.upload();
            texture.setFilter(true, false);
            key = next;
            return;
        }
        close();
        texW = image.getWidth();
        texH = image.getHeight();
        try {
            texture = new DynamicTexture(image);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            texture.setFilter(true, false);
            key = next;
        } catch (RuntimeException | Error failure) {
            if (texture == null) image.close();
            else texture.close();
            texture = null;
            throw failure;
        }
    }

    static NativeImage nativeImage(BufferedImage bitmap) {
        return nativeRegion(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight());
    }

    private static NativeImage nativeRegion(
            BufferedImage bitmap, int left, int top, int width, int height) {
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, height, false);
        try {
            copy(bitmap, image, left, top);
            return image;
        } catch (RuntimeException | Error ex) {
            image.close();
            throw ex;
        }
    }

    private static void copy(BufferedImage bitmap, NativeImage image, int left, int top) {
        // Only contiguous, direct TYPE_INT_ARGB / RGB camera plates are accepted here.
        int[] pixels = ((DataBufferInt) bitmap.getRaster().getDataBuffer()).getData();
        int stride = bitmap.getWidth();
        int alpha = bitmap.getColorModel().hasAlpha() ? 0 : 0xff000000;
        int width = image.getWidth(), height = image.getHeight();
        for (int y = 0; y < height; y++) {
            int i = (top + y) * stride + left;
            for (int x = 0; x < width; x++)
                image.setPixelRGBA(x, y, alpha | LandmarkCameraArt.swapRedBlue(pixels[i++]));
        }
    }

    /** Cut away the transparent centre before a panel reaches the render thread. */
    static final class Cuts implements AutoCloseable {
        final Box[] parts;
        final NativeImage[] images;

        Cuts(BufferedImage image, Box bounds, Box[] parts) {
            this.parts = parts;
            images = new NativeImage[parts.length];
            double sx = image.getWidth() / (double) bounds.width(),
                    sy = image.getHeight() / (double) bounds.height();
            try {
                for (int i = 0; i < parts.length; i++) {
                    Box b = parts[i];
                    int x = (int) Math.round((b.x() - bounds.x()) * sx),
                            y = (int) Math.round((b.y() - bounds.y()) * sy);
                    int w = (int) Math.round((b.right() - bounds.x()) * sx) - x;
                    int h = (int) Math.round((b.bottom() - bounds.y()) * sy) - y;
                    if (w > 0 && h > 0) images[i] = nativeRegion(image, x, y, w, h);
                }
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            } finally {
                image.flush();
            }
        }

        @Override
        public void close() {
            for (int i = 0; i < images.length; i++) {
                if (images[i] != null) images[i].close();
                images[i] = null;
            }
        }
    }

    static final class Strips implements AutoCloseable {
        private final CameraRoll.Slot<Cuts> jobs = new CameraRoll.Slot<>(Cuts::close);
        private final LandmarkCameraOverlay[] plates;
        private Object installed;
        private Box[] regions;

        Strips(String name, int count) {
            plates = new LandmarkCameraOverlay[count];
            for (int i = 0; i < count; i++) plates[i] = new LandmarkCameraOverlay(name + "_" + i);
        }

        void prepare(Object key, Supplier<Cuts> bake) {
            if (Objects.equals(installed, key)) {
                jobs.close();
                return;
            }
            jobs.request(key, bake);
        }

        boolean failed(Object wanted) {
            return jobs.failed(wanted);
        }

        boolean ready(Object wanted) {
            if (Objects.equals(wanted, installed)) return true;
            try (Cuts result = jobs.take(wanted)) {
                if (result == null) return false;
                for (int i = 0; i < plates.length; i++) {
                    NativeImage image = i < result.images.length ? result.images[i] : null;
                    if (image == null) {
                        plates[i].close();
                        continue;
                    }
                    result.images[i] = null;
                    plates[i].install(wanted, image);
                }
                regions = result.parts;
                installed = wanted;
                return true;
            }
        }

        void draw(GuiGraphics gui, float opacity) {
            if (regions == null) return;
            for (int i = 0; i < regions.length; i++) plates[i].draw(gui, regions[i], opacity);
        }

        @Override
        public void close() {
            jobs.close();
            installed = null;
            regions = null;
            for (var part : plates) part.close();
        }
    }

    static void begin(GuiGraphics gui, int w, int h) {
        gui.flush();
        gui.pose().pushPose();
        gui.pose().scale(gui.guiWidth() / (float) w, gui.guiHeight() / (float) h, 1);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.setColor(1, 1, 1, 1);
    }

    static void end(GuiGraphics gui) {
        gui.setColor(1, 1, 1, 1);
        gui.pose().popPose();
        RenderSystem.disableBlend();
    }

    void draw(GuiGraphics gui, Box b, float opacity) {
        draw(gui, b.x(), b.y(), b.width(), b.height(), opacity);
    }

    void draw(GuiGraphics gui, int x, int y, int width, int height, float opacity) {
        if (key == null || opacity <= 0) return;
        gui.setColor(1, 1, 1, opacity);
        gui.blit(id, x, y, width, height, 0f, 0f, texW, texH, texW, texH);
        gui.setColor(1, 1, 1, 1);
    }

    @Override
    public void close() {
        if (key != null) Minecraft.getInstance().getTextureManager().release(id);
        key = null;
        texture = null;
    }
}
