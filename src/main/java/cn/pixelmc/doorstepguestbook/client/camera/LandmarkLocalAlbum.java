package cn.pixelmc.doorstepguestbook.client.camera;

import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSpec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Optional;

/**
 * Local-only player photo album storing explicitly confirmed landmark photographs by SHA-256.
 *
 * <p>Unconfirmed or discarded captures are never persisted. Confirmed photos are kept even if
 * network upload later fails, are never uploaded automatically, and are isolated per server/save
 * using a non-reversible hashed folder name so plaintext server addresses or local paths never
 * appear on disk.
 */
public final class LandmarkLocalAlbum {
    public static final String SCOPE_SINGLEPLAYER = "sp";
    public static final String SCOPE_MULTIPLAYER = "mp";
    public static final String SCOPE_LOCAL = "local";
    private static final int SCOPE_HASH_HEX_LEN = 16;

    private final Path albumDir;

    public LandmarkLocalAlbum(Path albumDir) {
        this.albumDir = albumDir;
    }

    public Path albumDir() {
        return albumDir;
    }

    /**
     * Normalizes a server address (host/IP with optional port) so equivalent forms such as {@code
     * Example.COM} and {@code example.com:25565} map to the same hashed local scope while distinct
     * non-default ports stay isolated.
     */
    public static String normalizeServerIdentity(String rawAddress) {
        if (rawAddress == null) {
            return "";
        }
        String s = rawAddress.trim().toLowerCase(Locale.ROOT);
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        if (s.isEmpty()) {
            return "";
        }
        // Strip leading slash from InetSocketAddress.toString() forms such as "/127.0.0.1:25565".
        if (s.startsWith("/")) {
            s = s.substring(1);
        }
        if (s.startsWith("[")) {
            int close = s.indexOf(']');
            if (close > 0 && s.substring(close + 1).equals(":25565")) {
                return s.substring(0, close + 1);
            }
            return s;
        }
        int firstColon = s.indexOf(':');
        int lastColon = s.lastIndexOf(':');
        if (firstColon > 0 && firstColon == lastColon && s.endsWith(":25565")) {
            return s.substring(0, firstColon);
        }
        return s;
    }

    /**
     * Produces a safe, fixed-format folder name ({@code sp_<16hex>}, {@code mp_<16hex>}, or {@code
     * local_default}) that never leaks plaintext addresses, world names, or path separators.
     */
    public static String scopeDirectoryName(String scopeKind, String rawIdentity) {
        String kind =
                switch (scopeKind == null ? "" : scopeKind.trim().toLowerCase(Locale.ROOT)) {
                    case SCOPE_SINGLEPLAYER -> SCOPE_SINGLEPLAYER;
                    case SCOPE_MULTIPLAYER -> SCOPE_MULTIPLAYER;
                    default -> SCOPE_LOCAL;
                };
        if (rawIdentity == null || rawIdentity.isBlank()) {
            return SCOPE_LOCAL + "_default";
        }
        String normalized =
                SCOPE_MULTIPLAYER.equals(kind)
                        ? normalizeServerIdentity(rawIdentity)
                        : rawIdentity.trim().replace('\\', '/').toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return SCOPE_LOCAL + "_default";
        }
        String digest =
                LandmarkPhotoSpec.sha256Hex(
                        (kind + "\0" + normalized).getBytes(StandardCharsets.UTF_8));
        if (digest.length() < SCOPE_HASH_HEX_LEN) {
            return SCOPE_LOCAL + "_default";
        }
        return kind + "_" + digest.substring(0, SCOPE_HASH_HEX_LEN);
    }

    public static Path resolveScopedAlbumDir(Path gameDir, String scopeKind, String rawIdentity) {
        return gameDir.resolve("doorstep-guestbook")
                .resolve("album")
                .resolve(scopeDirectoryName(scopeKind, rawIdentity));
    }

    public Optional<Path> saveConfirmed(String sha256, String mime, byte[] encodedBytes) {
        String norm = LandmarkPhotoSpec.normalizeSha256(sha256);
        String ext = LandmarkPhotoSpec.extensionForMime(mime);
        if (!LandmarkPhotoSpec.isValidSha256(norm) || ext.isEmpty() || encodedBytes == null) {
            return Optional.empty();
        }
        try {
            Files.createDirectories(albumDir);
            Path target = albumDir.resolve(norm + "." + ext);
            if (Files.isRegularFile(target) && Files.size(target) == encodedBytes.length) {
                return Optional.of(target);
            }
            Path tmp = albumDir.resolve(norm + "." + System.nanoTime() + ".tmp");
            try {
                Files.write(tmp, encodedBytes);
                Files.move(
                        tmp,
                        target,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                if (Files.exists(tmp)) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
            return Optional.of(target);
        } catch (IOException ignored) {
            return Optional.empty();
        }
    }
}
