package cn.pixelmc.doorstepguestbook.landmark;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Iterator;
import java.util.Locale;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Authoritative image specification, strict JPEG container/tail/multi-frame pre-check + full decode
 * verification, and SHA-256 utilities for remote landmark photography.
 */
public final class LandmarkPhotoSpec {
    public static final int PROTOCOL_VERSION = 1;
    public static final int TARGET_WIDTH = 1280;
    public static final int TARGET_HEIGHT = 800;
    public static final int MAX_DECODE_PIXELS = TARGET_WIDTH * TARGET_HEIGHT;
    public static final int MIN_PHOTO_BYTES = 128;
    public static final int MAX_PHOTO_BYTES = 320 * 1024;
    public static final int CHUNK_SIZE = 24 * 1024;
    public static final int MAX_CHUNK_COUNT = (MAX_PHOTO_BYTES + CHUNK_SIZE - 1) / CHUNK_SIZE;
    public static final float MIN_ACCEPTABLE_JPEG_QUALITY = 0.78f;
    public static final long TICKET_TTL_MS = 15L * 60L * 1000L;
    public static final long UPLOAD_IDLE_TIMEOUT_MS = 45_000L;
    public static final int MAX_INFLIGHT_TOTAL_BYTES = 8 * 1024 * 1024;
    public static final int MAX_CHUNKS_PER_SECOND = 16;
    public static final long MIN_BEGIN_INTERVAL_MS = 1_500L;
    public static final long DEFAULT_STORE_MAX_BYTES = 64L * 1024L * 1024L;

    /** Primary universally-verifiable wire format on headless JDK 17 servers. */
    public static final String MIME_JPEG = "image/jpeg";

    private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

    private LandmarkPhotoSpec() {}

    public record ImageHeader(String mime, int width, int height) {}

    public record VerificationResult(
            boolean ok, String errorCode, String mime, int width, int height, String sha256) {
        public static VerificationResult ok(String mime, int width, int height, String sha256) {
            return new VerificationResult(true, "", mime, width, height, sha256);
        }

        public static VerificationResult fail(String errorCode) {
            return new VerificationResult(false, errorCode, "", 0, 0, "");
        }
    }

    public static boolean isAllowedMime(String mime) {
        return MIME_JPEG.equals(mime);
    }

    public static String extensionForMime(String mime) {
        return MIME_JPEG.equals(mime) ? "jpg" : "";
    }

    public static boolean isValidSha256(String value) {
        return value != null && SHA256_HEX.matcher(value).matches();
    }

    public static String normalizeSha256(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                int v = b & 0xff;
                out.append(Character.forDigit(v >>> 4, 16));
                out.append(Character.forDigit(v & 0x0f, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    public static int expectedChunkCount(int totalBytes) {
        if (totalBytes <= 0) {
            return 0;
        }
        return (totalBytes + CHUNK_SIZE - 1) / CHUNK_SIZE;
    }

    /**
     * Strictly verifies byte limits, JPEG container structure (single SOI, single SOF, no MPF
     * multi-frame markers, exact EOI tail without trailing garbage), exact 1280x800 dimensions,
     * full ImageIO decode integrity (proving no truncated/corrupt scan stream), and SHA-256 digest.
     *
     * <p>Should be invoked on a dedicated bounded worker thread on the server, never on the main
     * tick loop.
     */
    public static VerificationResult verifyEncodedImage(
            byte[] bytes, String declaredMime, String declaredSha256) {
        if (bytes == null || bytes.length < MIN_PHOTO_BYTES) {
            return VerificationResult.fail("IMAGE_TOO_SMALL");
        }
        if (bytes.length > MAX_PHOTO_BYTES) {
            return VerificationResult.fail("IMAGE_TOO_LARGE");
        }
        if (!isAllowedMime(declaredMime)) {
            return VerificationResult.fail("UNSUPPORTED_MIME");
        }
        String normSha = normalizeSha256(declaredSha256);
        if (!isValidSha256(normSha)) {
            return VerificationResult.fail("INVALID_SHA256");
        }

        // 1. Structural pre-check before touching ImageIO decoder (blocks pixel bombs, multi-frame,
        //    corrupt/missing EOI, or appended trailing payloads).
        ContainerCheck check = inspectStrictSingleFrameJpeg(bytes);
        if (!check.ok()) {
            return VerificationResult.fail(check.errorCode());
        }
        long pixels = (long) check.width() * (long) check.height();
        if (check.width() != TARGET_WIDTH
                || check.height() != TARGET_HEIGHT
                || pixels > MAX_DECODE_PIXELS) {
            return VerificationResult.fail("INVALID_DIMENSIONS");
        }

        // 2. Digest check before full decode so tampered streams fail fast.
        String actualSha = sha256Hex(bytes);
        if (!actualSha.equals(normSha)) {
            return VerificationResult.fail("SHA256_MISMATCH");
        }

        // 3. Full ImageIO decode verification under pre-verified 1280x800 pixel bound.
        String decodeError = verifyFullJpegDecode(bytes);
        if (decodeError != null) {
            return VerificationResult.fail(decodeError);
        }

        return VerificationResult.ok(MIME_JPEG, check.width(), check.height(), actualSha);
    }

    public static ImageHeader inspectHeader(byte[] bytes) {
        ContainerCheck check = inspectStrictSingleFrameJpeg(bytes);
        return check.ok() ? new ImageHeader(MIME_JPEG, check.width(), check.height()) : null;
    }

    private record ContainerCheck(boolean ok, String errorCode, int width, int height) {}

    /**
     * Parses a JPEG stream from SOI (FFD8) through markers and entropy-coded scan to EOI (FFD9),
     * rejecting:
     * <ul>
     *   <li>non-JPEG magic or missing/corrupt EOI tail;
     *   <li>trailing bytes after EOI;
     *   <li>multi-frame / nested SOI / APP2 MPF containers;
     *   <li>multiple SOF headers or invalid segment lengths.
     * </ul>
     */
    private static ContainerCheck inspectStrictSingleFrameJpeg(byte[] b) {
        if (b == null || b.length < 16) {
            return new ContainerCheck(false, "INVALID_IMAGE_HEADER", 0, 0);
        }
        int len = b.length;
        if ((b[0] & 0xff) != 0xff || (b[1] & 0xff) != 0xd8) {
            return new ContainerCheck(false, "INVALID_IMAGE_HEADER", 0, 0);
        }
        if ((b[len - 2] & 0xff) != 0xff || (b[len - 1] & 0xff) != 0xd9) {
            return new ContainerCheck(false, "CORRUPT_IMAGE_TAIL", 0, 0);
        }

        int i = 2;
        int segments = 0;
        int sofCount = 0;
        int width = 0;
        int height = 0;
        boolean sawSos = false;

        while (i < len && segments++ < 512) {
            if ((b[i] & 0xff) != 0xff) {
                return new ContainerCheck(false, "INVALID_IMAGE_CONTAINER", 0, 0);
            }
            while (i < len && (b[i] & 0xff) == 0xff) {
                i++;
            }
            if (i >= len) {
                return new ContainerCheck(false, "CORRUPT_IMAGE_TAIL", 0, 0);
            }
            int marker = b[i++] & 0xff;
            if (marker == 0xd8) {
                // Nested SOI -> multi-image container not allowed.
                return new ContainerCheck(false, "MULTI_FRAME_UNSUPPORTED", 0, 0);
            }
            if (marker == 0xd9) {
                if (i != len) {
                    return new ContainerCheck(false, "TRAILING_DATA_AFTER_EOI", 0, 0);
                }
                break;
            }
            if (marker == 0x01 || (marker >= 0xd0 && marker <= 0xd7)) {
                continue;
            }
            if (i + 1 >= len) {
                return new ContainerCheck(false, "CORRUPT_IMAGE_HEADER", 0, 0);
            }
            int segLen = u16be(b, i);
            if (segLen < 2 || i + segLen > len) {
                return new ContainerCheck(false, "CORRUPT_SEGMENT_LENGTH", 0, 0);
            }
            // Reject APP2 MPF (Multi-Picture Format "MPF\0") containers.
            if (marker == 0xe2
                    && segLen >= 6
                    && b[i + 2] == 'M'
                    && b[i + 3] == 'P'
                    && b[i + 4] == 'F'
                    && b[i + 5] == 0) {
                return new ContainerCheck(false, "MULTI_FRAME_UNSUPPORTED", 0, 0);
            }
            if (isSofMarker(marker)) {
                if (segLen < 7) {
                    return new ContainerCheck(false, "CORRUPT_SOF_HEADER", 0, 0);
                }
                sofCount++;
                if (sofCount > 1) {
                    return new ContainerCheck(false, "MULTI_FRAME_UNSUPPORTED", 0, 0);
                }
                height = u16be(b, i + 3);
                width = u16be(b, i + 5);
                if (width <= 0 || height <= 0) {
                    return new ContainerCheck(false, "INVALID_DIMENSIONS", 0, 0);
                }
            }
            i += segLen;
            if (marker == 0xda) {
                // Start of Scan: advance through entropy-coded data to next non-stuffed marker.
                sawSos = true;
                while (i < len - 1) {
                    if ((b[i] & 0xff) == 0xff) {
                        int next = b[i + 1] & 0xff;
                        if (next == 0x00) {
                            i += 2; // byte-stuffed 0xFF inside entropy stream
                            continue;
                        }
                        if (next >= 0xd0 && next <= 0xd7) {
                            i += 2; // restart marker RST0..RST7
                            continue;
                        }
                        if (next == 0xff) {
                            i++;
                            continue;
                        }
                        break; // next real marker (another SOS for progressive JPEG, or EOI)
                    }
                    i++;
                }
            }
        }

        if (!sawSos || sofCount != 1 || i != len) {
            return new ContainerCheck(false, "INCOMPLETE_IMAGE_STREAM", 0, 0);
        }
        return new ContainerCheck(true, "", width, height);
    }

    private static boolean isSofMarker(int marker) {
        return marker == 0xc0
                || marker == 0xc1
                || marker == 0xc2
                || marker == 0xc3
                || marker == 0xc5
                || marker == 0xc6
                || marker == 0xc7
                || marker == 0xc9
                || marker == 0xca
                || marker == 0xcb
                || marker == 0xcd
                || marker == 0xce
                || marker == 0xcf;
    }

    private static String verifyFullJpegDecode(byte[] bytes) {
        try (ImageInputStream iis =
                ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (iis == null) {
                return "DECODER_UNAVAILABLE";
            }
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("jpeg");
            if (!readers.hasNext()) {
                return "DECODER_UNAVAILABLE";
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, false, true);
                int numImages = reader.getNumImages(true);
                if (numImages != 1) {
                    return "MULTI_FRAME_UNSUPPORTED";
                }
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                if (w != TARGET_WIDTH || h != TARGET_HEIGHT) {
                    return "INVALID_DIMENSIONS";
                }
                BufferedImage decoded = reader.read(0);
                if (decoded == null) {
                    return "DECODE_FAILED";
                }
                try {
                    if (decoded.getWidth() != TARGET_WIDTH || decoded.getHeight() != TARGET_HEIGHT) {
                        return "INVALID_DIMENSIONS";
                    }
                } finally {
                    decoded.flush();
                }
                return null;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException corrupt) {
            return "DECODE_FAILED";
        }
    }

    private static int u16be(byte[] b, int o) {
        return ((b[o] & 0xff) << 8) | (b[o + 1] & 0xff);
    }
}
