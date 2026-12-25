package cn.pixelmc.doorstepguestbook.landmark;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * Pure-Java 8:5 centered crop, bicubic 1280x800 resize, and quality-floored JPEG encoder.
 *
 * <p>Never silently crushes quality below {@link LandmarkPhotoSpec#MIN_ACCEPTABLE_JPEG_QUALITY}.
 * If a highly dense scene still exceeds {@link LandmarkPhotoSpec#MAX_PHOTO_BYTES}, returns an
 * explicit error so the client retains the review preview and lets the player retry or reframe.
 */
public final class LandmarkPhotoCodec {
    private static final float[] QUALITY_LADDER = {0.92f, 0.88f, 0.84f, 0.80f, 0.78f};

    public record CropRect(int x, int y, int width, int height) {}

    public record EncodeResult(
            boolean ok,
            String errorCode,
            byte[] bytes,
            String mime,
            String sha256,
            int width,
            int height,
            float qualityUsed,
            int sourceCropWidth,
            int sourceCropHeight) {
        public static EncodeResult ok(
                byte[] bytes,
                String sha256,
                float qualityUsed,
                int sourceCropWidth,
                int sourceCropHeight) {
            return new EncodeResult(
                    true,
                    "",
                    bytes,
                    LandmarkPhotoSpec.MIME_JPEG,
                    sha256,
                    LandmarkPhotoSpec.TARGET_WIDTH,
                    LandmarkPhotoSpec.TARGET_HEIGHT,
                    qualityUsed,
                    sourceCropWidth,
                    sourceCropHeight);
        }

        public static EncodeResult fail(String errorCode, int sourceCropWidth, int sourceCropHeight) {
            return new EncodeResult(
                    false,
                    errorCode,
                    new byte[0],
                    "",
                    "",
                    0,
                    0,
                    0f,
                    sourceCropWidth,
                    sourceCropHeight);
        }
    }

    private LandmarkPhotoCodec() {}

    /** Computes the largest centered exact 8:5 crop inside any viewport size. */
    public static CropRect centeredCrop8x5(int sourceWidth, int sourceHeight) {
        if (sourceWidth <= 0 || sourceHeight <= 0) {
            return new CropRect(0, 0, 0, 0);
        }
        int cropW;
        int cropH;
        if ((long) sourceWidth * 5L >= (long) sourceHeight * 8L) {
            cropH = sourceHeight;
            cropW = Math.min(sourceWidth, (int) Math.round(sourceHeight * 8.0 / 5.0));
        } else {
            cropW = sourceWidth;
            cropH = Math.min(sourceHeight, (int) Math.round(sourceWidth * 5.0 / 8.0));
        }
        int x = Math.max(0, (sourceWidth - cropW) / 2);
        int y = Math.max(0, (sourceHeight - cropH) / 2);
        return new CropRect(x, y, cropW, cropH);
    }

    /** Crops centered 8:5 from {@code source}, scales to 1280x800, and encodes once to JPEG. */
    public static EncodeResult cropScaleAndEncode(BufferedImage source) {
        if (source == null || source.getWidth() <= 0 || source.getHeight() <= 0) {
            return EncodeResult.fail("EMPTY_SOURCE", 0, 0);
        }
        CropRect crop = centeredCrop8x5(source.getWidth(), source.getHeight());
        if (crop.width() <= 0 || crop.height() <= 0) {
            return EncodeResult.fail("EMPTY_CROP", 0, 0);
        }
        BufferedImage scaled =
                new BufferedImage(
                        LandmarkPhotoSpec.TARGET_WIDTH,
                        LandmarkPhotoSpec.TARGET_HEIGHT,
                        BufferedImage.TYPE_INT_RGB);
        try {
            Graphics2D g = scaled.createGraphics();
            try {
                g.setRenderingHint(
                        RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.setRenderingHint(
                        RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g.setRenderingHint(
                        RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.drawImage(
                        source,
                        0,
                        0,
                        LandmarkPhotoSpec.TARGET_WIDTH,
                        LandmarkPhotoSpec.TARGET_HEIGHT,
                        crop.x(),
                        crop.y(),
                        crop.x() + crop.width(),
                        crop.y() + crop.height(),
                        null);
            } finally {
                g.dispose();
            }
            return encodeScaledRgb(scaled, crop.width(), crop.height());
        } finally {
            scaled.flush();
        }
    }

    /** Encodes an already 1280x800 RGB image using the quality-floored adaptive ladder. */
    public static EncodeResult encodeScaledRgb(
            BufferedImage scaledRgb, int sourceCropWidth, int sourceCropHeight) {
        if (scaledRgb == null
                || scaledRgb.getWidth() != LandmarkPhotoSpec.TARGET_WIDTH
                || scaledRgb.getHeight() != LandmarkPhotoSpec.TARGET_HEIGHT) {
            return EncodeResult.fail("INVALID_DIMENSIONS", sourceCropWidth, sourceCropHeight);
        }
        for (float quality : QUALITY_LADDER) {
            if (quality < LandmarkPhotoSpec.MIN_ACCEPTABLE_JPEG_QUALITY - 0.0001f) {
                break;
            }
            byte[] encoded;
            try {
                encoded = writeJpeg(scaledRgb, quality);
            } catch (IOException io) {
                return EncodeResult.fail("ENCODE_FAILED", sourceCropWidth, sourceCropHeight);
            }
            if (encoded.length >= LandmarkPhotoSpec.MIN_PHOTO_BYTES
                    && encoded.length <= LandmarkPhotoSpec.MAX_PHOTO_BYTES) {
                String sha = LandmarkPhotoSpec.sha256Hex(encoded);
                return EncodeResult.ok(encoded, sha, quality, sourceCropWidth, sourceCropHeight);
            }
        }
        return EncodeResult.fail("IMAGE_TOO_COMPLEX", sourceCropWidth, sourceCropHeight);
    }

    public static byte[] writeJpeg(BufferedImage rgbImage, float quality) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new IOException("No JPEG ImageWriter available");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream baos = new ByteArrayOutputStream(96 * 1024);
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(baos)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(Math.max(0.1f, Math.min(1.0f, quality)));
            }
            writer.write(null, new IIOImage(rgbImage, null, null), param);
        } finally {
            writer.dispose();
        }
        return baos.toByteArray();
    }
}
