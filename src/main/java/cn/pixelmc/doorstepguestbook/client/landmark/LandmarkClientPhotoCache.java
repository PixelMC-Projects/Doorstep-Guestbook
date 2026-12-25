package cn.pixelmc.doorstepguestbook.client.landmark;

import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSpec;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Bounded client-side content-addressed LRU cache for PUBLIC authorized landmark photos only.
 *
 * <p>Locking discipline (strictly deadlock-free, zero render-thread blocking):
 *
 * <ul>
 *   <li>{@link #hotLock} protects ONLY fast in-memory state ({@code memCache}, {@code memBytes},
 *       invalidation tokens, write sequence numbers). It NEVER performs filesystem I/O, NEVER runs
 *       ImageIO decode, and NEVER acquires {@link #diskIoLock}.
 *   <li>{@link #diskIoLock} serializes filesystem scanning, bounded file reads, atomic writes,
 *       deletes, and disk LRU metadata. It may briefly acquire {@link #hotLock} (strict lock order
 *       {@code diskIoLock -> hotLock}), and releases BOTH locks during CPU-heavy ImageIO decoding.
 *   <li>Every key MUST pass {@link LandmarkPhotoSpec#isValidSha256} before path resolution or
 *       deletion; symlinks and unbounded reads are strictly rejected.
 * </ul>
 */
public final class LandmarkClientPhotoCache {
    public static final long DEFAULT_MAX_DISK_BYTES = 32L * 1024L * 1024L;
    public static final long DEFAULT_MAX_MEM_BYTES = 4L * 1024L * 1024L;

    private static final BooleanSupplier ALWAYS_VALID = () -> true;

    public record DeleteTicket(String normSha, long invalidationToken, long expectedWriteSeq) {}

    private record DiskEntry(String sha256, int sizeBytes, long touchedAtMs) {}

    private final Path cacheDir;
    private final long maxDiskBytes;
    private final long maxMemBytes;
    private final LongSupplier clockMs;

    /** Fast in-memory / generation lock: NEVER held during disk I/O, ImageIO, or waiting on IO. */
    private final Object hotLock = new Object();

    /** Serializes disk scan / read / write / delete / diskIndex mutations. */
    private final Object diskIoLock = new Object();

    // Guarded by hotLock
    private final Map<String, byte[]> memCache = new LinkedHashMap<>(32, 0.75f, true);
    private final Map<String, Long> invalidationGen = new HashMap<>();
    private final Map<String, Long> lastWriteSeq = new HashMap<>();
    private final Map<String, Long> pendingDeleteWriteSeq = new HashMap<>();
    private long memBytes;
    private long globalGen;
    private long writeSeqCounter;

    // Guarded by diskIoLock
    private final Map<String, DiskEntry> diskIndex = new LinkedHashMap<>(64, 0.75f, true);
    private volatile boolean diskScanned;
    private long diskBytes;

    public LandmarkClientPhotoCache(Path cacheDir, long maxDiskBytes, long maxMemBytes) {
        this(cacheDir, maxDiskBytes, maxMemBytes, System::currentTimeMillis);
    }

    public LandmarkClientPhotoCache(
            Path cacheDir, long maxDiskBytes, long maxMemBytes, LongSupplier clockMs) {
        this.cacheDir = cacheDir != null ? cacheDir.toAbsolutePath().normalize() : null;
        this.maxDiskBytes = Math.max(LandmarkPhotoSpec.MAX_PHOTO_BYTES * 2L, maxDiskBytes);
        this.maxMemBytes = Math.max(LandmarkPhotoSpec.MAX_PHOTO_BYTES * 2L, maxMemBytes);
        this.clockMs = clockMs != null ? clockMs : System::currentTimeMillis;
    }

    public Path cacheDir() {
        return cacheDir;
    }

    private static String validShaOrEmpty(String raw) {
        String norm = LandmarkPhotoSpec.normalizeSha256(raw);
        return LandmarkPhotoSpec.isValidSha256(norm) ? norm : "";
    }

    private Path safePhotoPath(String validSha) {
        if (cacheDir == null || !LandmarkPhotoSpec.isValidSha256(validSha)) {
            return null;
        }
        Path resolved = cacheDir.resolve(validSha + ".jpg").normalize();
        if (resolved.getParent() == null || !resolved.getParent().equals(cacheDir)) {
            return null;
        }
        return resolved;
    }

    private boolean isCacheDirSafe() {
        if (cacheDir == null) {
            return false;
        }
        if (Files.isSymbolicLink(cacheDir)) {
            return false;
        }
        return !Files.exists(cacheDir, LinkOption.NOFOLLOW_LINKS)
                || Files.isDirectory(cacheDir, LinkOption.NOFOLLOW_LINKS);
    }

    private static byte[] readBoundedRegularFile(Path file) throws IOException {
        BasicFileAttributes attrs =
                Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attrs.isRegularFile() || attrs.isSymbolicLink()) {
            return null;
        }
        long declaredSize = attrs.size();
        if (declaredSize < LandmarkPhotoSpec.MIN_PHOTO_BYTES
                || declaredSize > LandmarkPhotoSpec.MAX_PHOTO_BYTES) {
            return null;
        }
        int maxAllowed = LandmarkPhotoSpec.MAX_PHOTO_BYTES;
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) declaredSize);
        byte[] buf = new byte[8192];
        int total = 0;
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            int read;
            while ((read = in.read(buf)) >= 0) {
                if (read == 0) {
                    continue;
                }
                total += read;
                if (total > maxAllowed) {
                    return null;
                }
                out.write(buf, 0, read);
            }
        }
        if (total < LandmarkPhotoSpec.MIN_PHOTO_BYTES) {
            return null;
        }
        return out.toByteArray();
    }

    // Must be called under diskIoLock (NEVER under hotLock).
    private void ensureDiskScannedLocked() {
        if (diskScanned) {
            return;
        }
        diskScanned = true;
        if (!isCacheDirSafe() || !Files.isDirectory(cacheDir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        List<DiskEntry> found = new ArrayList<>();
        try (var stream = Files.list(cacheDir)) {
            for (Path file : stream.toList()) {
                if (Files.isSymbolicLink(file)) {
                    continue;
                }
                BasicFileAttributes attrs;
                try {
                    attrs =
                            Files.readAttributes(
                                    file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                } catch (IOException ignored) {
                    continue;
                }
                if (!attrs.isRegularFile() || attrs.isSymbolicLink()) {
                    continue;
                }
                String name = file.getFileName().toString();
                if (!name.endsWith(".jpg")) {
                    continue;
                }
                String stem = name.substring(0, name.length() - 4);
                if (!LandmarkPhotoSpec.isValidSha256(stem)) {
                    continue;
                }
                long sz = attrs.size();
                if (sz < LandmarkPhotoSpec.MIN_PHOTO_BYTES
                        || sz > LandmarkPhotoSpec.MAX_PHOTO_BYTES) {
                    continue;
                }
                found.add(new DiskEntry(stem, (int) sz, attrs.lastModifiedTime().toMillis()));
            }
        } catch (IOException ignored) {
            return;
        }
        found.sort(Comparator.comparingLong(DiskEntry::touchedAtMs));
        for (DiskEntry e : found) {
            diskIndex.put(e.sha256(), e);
            diskBytes += e.sizeBytes();
        }
        evictDiskLocked();
    }

    // Must be called under diskIoLock; executes any deferred delete for norm before reading.
    private void flushPendingDeleteLocked(String norm) {
        Long pendingSeq;
        long currentSeq;
        synchronized (hotLock) {
            pendingSeq = pendingDeleteWriteSeq.get(norm);
            currentSeq = lastWriteSeq.getOrDefault(norm, 0L);
        }
        if (pendingSeq == null) {
            return;
        }
        if (pendingSeq == currentSeq) {
            if (isCacheDirSafe()) {
                Path target = safePhotoPath(norm);
                if (target != null) {
                    try {
                        if (!Files.isSymbolicLink(target)) {
                            Files.deleteIfExists(target);
                        }
                    } catch (IOException ignored) {
                        // Best effort delete.
                    }
                }
            }
            removeDiskMetaLocked(norm);
        }
        synchronized (hotLock) {
            Long still = pendingDeleteWriteSeq.get(norm);
            if (still != null && still.equals(pendingSeq)) {
                pendingDeleteWriteSeq.remove(norm);
            }
        }
    }

    private long currentTokenLocked(String validSha) {
        return globalGen + invalidationGen.getOrDefault(validSha, 0L);
    }

    /** Current invalidation token for {@code expectedSha256}; changes on invalidate/clearMemory. */
    public long currentToken(String expectedSha256) {
        String norm = validShaOrEmpty(expectedSha256);
        if (norm.isEmpty()) {
            return -1L;
        }
        synchronized (hotLock) {
            return currentTokenLocked(norm);
        }
    }

    /**
     * Render-thread-safe memory-only cache lookup. Acquires ONLY {@link #hotLock}; never waits on
     * disk I/O, never scans directories, and never decodes JPEGs.
     */
    public Optional<byte[]> getMemoryVerified(String expectedSha256) {
        String norm = validShaOrEmpty(expectedSha256);
        if (norm.isEmpty()) {
            return Optional.empty();
        }
        byte[] copy;
        synchronized (hotLock) {
            byte[] mem = memCache.get(norm);
            if (mem == null) {
                return Optional.empty();
            }
            copy = mem.clone();
        }
        if (LandmarkPhotoSpec.sha256Hex(copy).equals(norm)) {
            return Optional.of(copy);
        }
        synchronized (hotLock) {
            removeMemoryLocked(norm);
        }
        return Optional.empty();
    }

    /**
     * Full verified lookup (memory first, then disk with strict container + full ImageIO decode +
     * LRU mtime refresh). Call on a background worker thread in production.
     */
    public Optional<byte[]> getVerified(String expectedSha256) {
        Optional<byte[]> mem = getMemoryVerified(expectedSha256);
        if (mem.isPresent()) {
            return mem;
        }
        long token = currentToken(expectedSha256);
        if (token < 0L) {
            return Optional.empty();
        }
        return getDiskVerifiedIfUnchanged(expectedSha256, token, ALWAYS_VALID);
    }

    public Optional<byte[]> getDiskVerifiedIfUnchanged(String expectedSha256, long expectedToken) {
        return getDiskVerifiedIfUnchanged(expectedSha256, expectedToken, ALWAYS_VALID);
    }

    /**
     * Worker-thread disk lookup + full verification. Never holds {@link #hotLock} during disk I/O
     * or ImageIO decode, never holds {@link #diskIoLock} during ImageIO decode, refuses to
     * resurrect invalidated/disconnected entries, and never deletes a newer valid write when
     * cleaning up stale corrupt bytes.
     */
    public Optional<byte[]> getDiskVerifiedIfUnchanged(
            String expectedSha256, long expectedToken, BooleanSupplier stillValid) {
        String norm = validShaOrEmpty(expectedSha256);
        if (norm.isEmpty()) {
            return Optional.empty();
        }
        BooleanSupplier guard = stillValid != null ? stillValid : ALWAYS_VALID;

        // 1. Fast pre-check under hotLock only.
        synchronized (hotLock) {
            if (currentTokenLocked(norm) != expectedToken || !guard.getAsBoolean()) {
                return Optional.empty();
            }
            byte[] mem = memCache.get(norm);
            if (mem != null) {
                if (LandmarkPhotoSpec.sha256Hex(mem).equals(norm)) {
                    return Optional.of(mem.clone());
                }
                removeMemoryLocked(norm);
            }
        }

        // 2. Bounded disk read under diskIoLock (NEVER holding hotLock during filesystem I/O).
        byte[] bytes;
        long readWriteSeq;
        Path file;
        synchronized (diskIoLock) {
            ensureDiskScannedLocked();
            flushPendingDeleteLocked(norm);
            synchronized (hotLock) {
                if (currentTokenLocked(norm) != expectedToken || !guard.getAsBoolean()) {
                    return Optional.empty();
                }
                readWriteSeq = lastWriteSeq.getOrDefault(norm, 0L);
            }
            if (!diskIndex.containsKey(norm) || !isCacheDirSafe()) {
                return Optional.empty();
            }
            file = safePhotoPath(norm);
            if (file == null) {
                removeDiskMetaLocked(norm);
                return Optional.empty();
            }
            try {
                if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(file)) {
                    removeDiskMetaLocked(norm);
                    return Optional.empty();
                }
                bytes = readBoundedRegularFile(file);
            } catch (IOException ignored) {
                return Optional.empty();
            }
        }

        // 3. Full JPEG container + ImageIO decode OUTSIDE both hotLock and diskIoLock!
        boolean valid =
                bytes != null
                        && LandmarkPhotoSpec.verifyEncodedImage(
                                        bytes, LandmarkPhotoSpec.MIME_JPEG, norm)
                                .ok();

        // 4. Corrupt bytes cleanup: re-acquire diskIoLock and verify no newer write superseded us.
        if (!valid) {
            synchronized (diskIoLock) {
                boolean sameFileVersion;
                synchronized (hotLock) {
                    sameFileVersion =
                            currentTokenLocked(norm) == expectedToken
                                    && lastWriteSeq.getOrDefault(norm, 0L) == readWriteSeq;
                }
                if (sameFileVersion) {
                    try {
                        if (!Files.isSymbolicLink(file)) {
                            Files.deleteIfExists(file);
                        }
                    } catch (IOException ignored) {
                        // Best effort corrupt-file cleanup.
                    }
                    removeDiskMetaLocked(norm);
                }
            }
            return Optional.empty();
        }

        // 5. Verified hit: promote to memory & refresh LRU mtime ONLY if still valid.
        long touchedAt = clockMs.getAsLong();
        synchronized (diskIoLock) {
            synchronized (hotLock) {
                if (currentTokenLocked(norm) != expectedToken || !guard.getAsBoolean()) {
                    return Optional.empty();
                }
                putMemoryLocked(norm, bytes.clone());
            }
            DiskEntry prev = diskIndex.get(norm);
            if (prev != null) {
                diskIndex.put(norm, new DiskEntry(norm, bytes.length, touchedAt));
            }
            try {
                if (!Files.isSymbolicLink(file)
                        && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    Files.setLastModifiedTime(file, FileTime.fromMillis(touchedAt));
                }
            } catch (IOException ignored) {
                // Best effort LRU timestamp refresh.
            }
        }
        return Optional.of(bytes.clone());
    }

    /**
     * Strict verifying put (verifies full JPEG container + ImageIO decode + SHA-256 outside locks,
     * then stores in memory and bounded disk cache).
     */
    public boolean putVerified(String expectedSha256, byte[] bytes) {
        String norm = validShaOrEmpty(expectedSha256);
        if (norm.isEmpty() || bytes == null) {
            return false;
        }
        if (bytes.length < LandmarkPhotoSpec.MIN_PHOTO_BYTES
                || bytes.length > LandmarkPhotoSpec.MAX_PHOTO_BYTES) {
            return false;
        }
        long token = currentToken(norm);
        if (!LandmarkPhotoSpec.verifyEncodedImage(bytes, LandmarkPhotoSpec.MIME_JPEG, norm).ok()) {
            return false;
        }
        return putAlreadyVerifiedIfUnchanged(norm, bytes, token, ALWAYS_VALID);
    }

    public boolean putAlreadyVerifiedIfUnchanged(
            String expectedSha256, byte[] verifiedBytes, long expectedToken) {
        return putAlreadyVerifiedIfUnchanged(
                expectedSha256, verifiedBytes, expectedToken, ALWAYS_VALID);
    }

    /**
     * Stores bytes that have ALREADY passed {@link LandmarkPhotoSpec#verifyEncodedImage} on a
     * worker thread. Never holds {@link #hotLock} across disk I/O, never resurrects invalidated or
     * disconnected sessions, and cleans up any moved file if invalidation raced with the move.
     */
    public boolean putAlreadyVerifiedIfUnchanged(
            String expectedSha256,
            byte[] verifiedBytes,
            long expectedToken,
            BooleanSupplier stillValid) {
        String norm = validShaOrEmpty(expectedSha256);
        if (norm.isEmpty()
                || verifiedBytes == null
                || verifiedBytes.length < LandmarkPhotoSpec.MIN_PHOTO_BYTES
                || verifiedBytes.length > LandmarkPhotoSpec.MAX_PHOTO_BYTES) {
            return false;
        }
        BooleanSupplier guard = stillValid != null ? stillValid : ALWAYS_VALID;

        synchronized (hotLock) {
            if (currentTokenLocked(norm) != expectedToken || !guard.getAsBoolean()) {
                return false;
            }
        }

        long now = clockMs.getAsLong();
        synchronized (diskIoLock) {
            ensureDiskScannedLocked();
            synchronized (hotLock) {
                if (currentTokenLocked(norm) != expectedToken || !guard.getAsBoolean()) {
                    return false;
                }
            }

            boolean wroteDisk = false;
            Path target = isCacheDirSafe() ? safePhotoPath(norm) : null;
            if (target != null) {
                Path tmp = null;
                try {
                    Files.createDirectories(cacheDir);
                    if (!Files.isSymbolicLink(cacheDir) && !Files.isSymbolicLink(target)) {
                        tmp = cacheDir.resolve(norm + "." + System.nanoTime() + ".tmp").normalize();
                        if (tmp.getParent() != null && tmp.getParent().equals(cacheDir)) {
                            Files.write(tmp, verifiedBytes);
                            synchronized (hotLock) {
                                if (currentTokenLocked(norm) != expectedToken
                                        || !guard.getAsBoolean()) {
                                    Files.deleteIfExists(tmp);
                                    return false;
                                }
                            }
                            try {
                                Files.move(
                                        tmp,
                                        target,
                                        StandardCopyOption.REPLACE_EXISTING,
                                        StandardCopyOption.ATOMIC_MOVE);
                            } catch (IOException atomicUnsupported) {
                                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                            }
                            wroteDisk = true;
                        }
                    }
                } catch (IOException ignored) {
                    wroteDisk = false;
                } finally {
                    if (tmp != null) {
                        try {
                            Files.deleteIfExists(tmp);
                        } catch (IOException ignored) {
                            // Best effort temp cleanup.
                        }
                    }
                }
            }

            boolean committed;
            synchronized (hotLock) {
                if (currentTokenLocked(norm) == expectedToken && guard.getAsBoolean()) {
                    putMemoryLocked(norm, verifiedBytes.clone());
                    lastWriteSeq.put(norm, ++writeSeqCounter);
                    pendingDeleteWriteSeq.remove(norm);
                    committed = true;
                } else {
                    committed = false;
                }
            }

            if (!committed) {
                // Invalidated or disconnected right during move: undo our move while still holding
                // diskIoLock so no newer writer could have written target yet.
                if (wroteDisk && target != null) {
                    try {
                        if (!Files.isSymbolicLink(target)) {
                            Files.deleteIfExists(target);
                        }
                    } catch (IOException ignored) {
                        // Best effort rollback.
                    }
                    removeDiskMetaLocked(norm);
                }
                return false;
            }

            if (wroteDisk && target != null) {
                try {
                    Files.setLastModifiedTime(target, FileTime.fromMillis(now));
                } catch (IOException ignored) {
                    // Best effort timestamp.
                }
                DiskEntry prev = diskIndex.remove(norm);
                if (prev != null) {
                    diskBytes = Math.max(0L, diskBytes - prev.sizeBytes());
                }
                diskIndex.put(norm, new DiskEntry(norm, verifiedBytes.length, now));
                diskBytes += verifiedBytes.length;
                evictDiskLocked();
            }
            return true;
        }
    }

    /**
     * Synchronous invalidate (memory + disk). Enforces {@link LandmarkPhotoSpec#isValidSha256}
     * before any path resolution or deletion.
     */
    public void invalidate(String sha256) {
        DeleteTicket ticket = invalidateMemoryAndReserveDiskDelete(sha256);
        if (ticket != null) {
            deleteDiskFileIfToken(ticket);
        }
    }

    /**
     * Render-thread-safe half of invalidation: acquires ONLY {@link #hotLock}, immediately clears
     * memory, bumps the per-hash invalidation token, and marks any older disk file pending delete
     * so no concurrent lookup can serve it before the off-thread delete runs.
     */
    public DeleteTicket invalidateMemoryAndReserveDiskDelete(String sha256) {
        String norm = validShaOrEmpty(sha256);
        if (norm.isEmpty()) {
            return null;
        }
        synchronized (hotLock) {
            long nextGen = invalidationGen.getOrDefault(norm, 0L) + 1L;
            invalidationGen.put(norm, nextGen);
            long token = globalGen + nextGen;
            long expectedWrite = lastWriteSeq.getOrDefault(norm, 0L);
            pendingDeleteWriteSeq.put(norm, expectedWrite);
            removeMemoryLocked(norm);
            return new DeleteTicket(norm, token, expectedWrite);
        }
    }

    /**
     * Off-thread half of invalidation: acquires {@link #diskIoLock} and deletes the on-disk file
     * ONLY if no newer valid write has superseded {@code ticket}.
     */
    public void deleteDiskFileIfToken(DeleteTicket ticket) {
        if (ticket == null || !LandmarkPhotoSpec.isValidSha256(ticket.normSha())) {
            return;
        }
        String norm = ticket.normSha();
        synchronized (diskIoLock) {
            boolean shouldDelete;
            synchronized (hotLock) {
                shouldDelete =
                        currentTokenLocked(norm) == ticket.invalidationToken()
                                && lastWriteSeq.getOrDefault(norm, 0L) == ticket.expectedWriteSeq();
            }
            if (!shouldDelete) {
                return;
            }
            if (isCacheDirSafe()) {
                Path target = safePhotoPath(norm);
                if (target != null) {
                    try {
                        if (!Files.isSymbolicLink(target)) {
                            Files.deleteIfExists(target);
                        }
                    } catch (IOException ignored) {
                        // Best effort delete.
                    }
                }
            }
            removeDiskMetaLocked(norm);
            synchronized (hotLock) {
                Long pending = pendingDeleteWriteSeq.get(norm);
                if (pending != null && pending.equals(ticket.expectedWriteSeq())) {
                    pendingDeleteWriteSeq.remove(norm);
                }
            }
        }
    }

    /** Render-thread-safe memory clear; acquires ONLY {@link #hotLock}. */
    public void clearMemory() {
        synchronized (hotLock) {
            globalGen++;
            memCache.clear();
            memBytes = 0L;
        }
    }

    public long diskBytes() {
        synchronized (diskIoLock) {
            ensureDiskScannedLocked();
            return diskBytes;
        }
    }

    public long memBytes() {
        synchronized (hotLock) {
            return memBytes;
        }
    }

    public int diskCount() {
        synchronized (diskIoLock) {
            ensureDiskScannedLocked();
            return diskIndex.size();
        }
    }

    // Must be called under hotLock.
    private void putMemoryLocked(String norm, byte[] copy) {
        byte[] prev = memCache.remove(norm);
        if (prev != null) {
            memBytes = Math.max(0L, memBytes - prev.length);
        }
        memCache.put(norm, copy);
        memBytes += copy.length;
        var it = memCache.entrySet().iterator();
        while (memBytes > maxMemBytes && it.hasNext()) {
            byte[] evicted = it.next().getValue();
            it.remove();
            memBytes = Math.max(0L, memBytes - evicted.length);
        }
    }

    // Must be called under hotLock.
    private void removeMemoryLocked(String norm) {
        byte[] prev = memCache.remove(norm);
        if (prev != null) {
            memBytes = Math.max(0L, memBytes - prev.length);
        }
    }

    // Must be called under diskIoLock.
    private void removeDiskMetaLocked(String norm) {
        DiskEntry prev = diskIndex.remove(norm);
        if (prev != null) {
            diskBytes = Math.max(0L, diskBytes - prev.sizeBytes());
        }
    }

    // Must be called under diskIoLock.
    private void evictDiskLocked() {
        var it = diskIndex.entrySet().iterator();
        while (diskBytes > maxDiskBytes && it.hasNext()) {
            DiskEntry oldest = it.next().getValue();
            it.remove();
            diskBytes = Math.max(0L, diskBytes - oldest.sizeBytes());
            if (isCacheDirSafe()) {
                Path target = safePhotoPath(oldest.sha256());
                if (target != null) {
                    try {
                        if (!Files.isSymbolicLink(target)) {
                            Files.deleteIfExists(target);
                        }
                    } catch (IOException ignored) {
                        // Best effort eviction.
                    }
                }
            }
        }
    }
}
