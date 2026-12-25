package cn.pixelmc.doorstepguestbook.client.landmark;

import cn.pixelmc.doorstepguestbook.client.camera.LandmarkLocalAlbum;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Resolves a safe, hashed local scope identifier for client-side landmark caches so photos from
 * distinct servers or singleplayer saves stay isolated without placing plaintext hostnames, IPs, or
 * save names into filesystem paths.
 */
public final class LandmarkClientScope {
    public static final String DEFAULT_SCOPE_FOLDER = LandmarkLocalAlbum.SCOPE_LOCAL + "_default";
    private static final Pattern SAFE_SCOPE_FOLDER = Pattern.compile("[a-z0-9_]{3,32}");

    private LandmarkClientScope() {}

    /**
     * Computes a safe hashed cache directory name for the given scope kind ({@code sp}, {@code mp},
     * or {@code local}) and raw identity.
     */
    public static String scopeFolderName(String scopeKind, String rawIdentity) {
        String candidate = LandmarkLocalAlbum.scopeDirectoryName(scopeKind, rawIdentity);
        return isSafeScopeFolder(candidate) ? candidate : DEFAULT_SCOPE_FOLDER;
    }

    public static boolean isSafeScopeFolder(String folder) {
        return folder != null && SAFE_SCOPE_FOLDER.matcher(folder).matches();
    }

    /**
     * Resolves {@code <gameDir>/pixelmc/landmark_photo_cache/<scopeFolder>} strictly under the
     * cache root, rejecting any malformed or traversal scope names.
     */
    public static Path resolveScopedCacheDir(Path gameDir, String scopeFolder) {
        if (gameDir == null) {
            return null;
        }
        String safe = isSafeScopeFolder(scopeFolder) ? scopeFolder : DEFAULT_SCOPE_FOLDER;
        Path root =
                gameDir.toAbsolutePath()
                        .normalize()
                        .resolve("pixelmc")
                        .resolve("landmark_photo_cache");
        Path resolved = root.resolve(safe).normalize();
        if (resolved.getParent() == null || !resolved.getParent().equals(root)) {
            return root.resolve(DEFAULT_SCOPE_FOLDER);
        }
        return resolved;
    }

    /**
     * Resolves the current Minecraft client's hashed scope folder. Safe to call in headless tests
     * where {@link Minecraft#getInstance()} is unavailable.
     */
    public static String resolveCurrentScopeFolder() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                return DEFAULT_SCOPE_FOLDER;
            }
            if (mc.getSingleplayerServer() != null) {
                Path worldRoot =
                        mc.getSingleplayerServer()
                                .getWorldPath(LevelResource.ROOT)
                                .toAbsolutePath()
                                .normalize();
                return scopeFolderName(LandmarkLocalAlbum.SCOPE_SINGLEPLAYER, worldRoot.toString());
            }
            if (mc.getCurrentServer() != null
                    && mc.getCurrentServer().ip != null
                    && !mc.getCurrentServer().ip.isBlank()) {
                return scopeFolderName(
                        LandmarkLocalAlbum.SCOPE_MULTIPLAYER, mc.getCurrentServer().ip);
            }
            if (mc.getConnection() != null
                    && mc.getConnection().getConnection() != null
                    && mc.getConnection().getConnection().getRemoteAddress() != null) {
                return scopeFolderName(
                        LandmarkLocalAlbum.SCOPE_MULTIPLAYER,
                        mc.getConnection().getConnection().getRemoteAddress().toString());
            }
        } catch (Throwable ignored) {
            // Headless unit test environment.
        }
        return DEFAULT_SCOPE_FOLDER;
    }
}
