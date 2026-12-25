package cn.pixelmc.doorstepguestbook.client.landmark;

import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSpec;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Pure-Java off-thread thumbnail decoder for owner guestbook landmark previews.
 *
 * <p>Validates pack photo size, strict single-frame JPEG container structure, and exact {@code
 * 1280x800} source dimensions before allocating any decoded pixel buffer, then performs a single
 * high-quality bicubic scale to an exact {@code 512x320} non-premultiplied {@link
 * BufferedImage#TYPE_INT_ARGB} image. Touches no Minecraft, OpenGL, or threading APIs.
 */
public final class LandmarkDeskThumbnail {
    public static final int WIDTH = 512;
    public static final int HEIGHT = 320;

    private LandmarkDeskThumbnail() {}

    /**
     * Decodes a pack-compliant {@code 1280x800} JPEG into an exact {@code 512x320}
     * non-premultiplied {@link BufferedImage#TYPE_INT_ARGB} image.
     *
     * <p>Caller owns calling {@link BufferedImage#flush()} on the returned image when finished.
     */
    public static BufferedImage decode(byte[] jpeg) throws IOException {
        if (jpeg == null || jpeg.length < LandmarkPhotoSpec.MIN_PHOTO_BYTES) {
            throw new IOException("Thumbnail JPEG is missing or smaller than MIN_PHOTO_BYTES");
        }
        if (jpeg.length > LandmarkPhotoSpec.MAX_PHOTO_BYTES) {
            throw new IOException("Thumbnail JPEG exceeds MAX_PHOTO_BYTES: " + jpeg.length);
        }

        // Strict single-frame container + dimension pre-check BEFORE touching ImageIO decoder.
        LandmarkPhotoSpec.ImageHeader header = LandmarkPhotoSpec.inspectHeader(jpeg);
        if (header == null || !LandmarkPhotoSpec.isAllowedMime(header.mime())) {
            throw new IOException("Invalid or non-pack JPEG container");
        }
        long pixels = (long) header.width() * (long) header.height();
        if (header.width() != LandmarkPhotoSpec.TARGET_WIDTH
                || header.height() != LandmarkPhotoSpec.TARGET_HEIGHT
                || pixels <= 0L
                || pixels > LandmarkPhotoSpec.MAX_DECODE_PIXELS) {
            throw new IOException(
                    "Unsupported JPEG dimensions: " + header.width() + "x" + header.height());
        }

        BufferedImage src = decodeStrictJpeg(jpeg);
        BufferedImage out = null;
        boolean succeeded = false;
        try {
            out = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2 = out.createGraphics();
            try {
                g2.setComposite(AlphaComposite.Src);
                g2.setRenderingHint(
                        RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2.setRenderingHint(
                        RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g2.setRenderingHint(
                        RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.drawImage(src, 0, 0, WIDTH, HEIGHT, null);
            } finally {
                g2.dispose();
            }
            succeeded = true;
            return out;
        } catch (RuntimeException failure) {
            throw new IOException("Failed to scale thumbnail image", failure);
        } finally {
            src.flush();
            if (!succeeded && out != null) {
                out.flush();
            }
        }
    }

    private static BufferedImage decodeStrictJpeg(byte[] jpeg) throws IOException {
        try (ImageInputStream iis =
                ImageIO.createImageInputStream(new ByteArrayInputStream(jpeg))) {
            if (iis == null) {
                throw new IOException("ImageInputStream unavailable");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("jpeg");
            if (!readers.hasNext()) {
                throw new IOException("JPEG ImageReader unavailable");
            }
            ImageReader reader = readers.next();
            try {
                String[] decodeWarning = new String[1];
                reader.addIIOReadWarningListener(
                        (source, warning) -> {
                            if (decodeWarning[0] == null) {
                                decodeWarning[0] =
                                        warning != null ? warning : "JPEG decode warning";
                            }
                        });
                reader.setInput(iis, false, true);
                if (reader.getNumImages(true) != 1) {
                    throw new IOException("Multi-frame JPEG is not supported");
                }
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                long pixels = (long) w * (long) h;
                if (w != LandmarkPhotoSpec.TARGET_WIDTH
                        || h != LandmarkPhotoSpec.TARGET_HEIGHT
                        || pixels <= 0L
                        || pixels > LandmarkPhotoSpec.MAX_DECODE_PIXELS) {
                    throw new IOException(
                            "Reader reported invalid JPEG dimensions: " + w + "x" + h);
                }
                BufferedImage decoded = reader.read(0);
                if (decodeWarning[0] != null) {
                    if (decoded != null) {
                        decoded.flush();
                    }
                    throw new IOException("Corrupt or truncated JPEG stream: " + decodeWarning[0]);
                }
                if (decoded == null) {
                    throw new IOException("JPEG reader returned null image");
                }
                if (decoded.getWidth() != LandmarkPhotoSpec.TARGET_WIDTH
                        || decoded.getHeight() != LandmarkPhotoSpec.TARGET_HEIGHT) {
                    decoded.flush();
                    throw new IOException(
                            "Decoded JPEG dimensions mismatch: "
                                    + decoded.getWidth()
                                    + "x"
                                    + decoded.getHeight());
                }
                return decoded;
            } catch (RuntimeException corrupt) {
                throw new IOException("Corrupt JPEG stream", corrupt);
            } finally {
                reader.dispose();
            }
        }
    }
}
