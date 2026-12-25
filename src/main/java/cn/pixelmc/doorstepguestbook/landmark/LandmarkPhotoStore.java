package cn.pixelmc.doorstepguestbook.landmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Content-addressed on-disk photo cache keyed by SHA-256 with atomic write, bounded LRU draft
 * quota, and pinned hash protection for publicly registered / archived landmark photos.
 */
public final class LandmarkPhotoStore {
    public record StoredMeta(String sha256, String mime, int sizeBytes, long touchedAtMs) {}

    private static final String PINNED_FILE = "pinned_hashes.txt";

    private final Path rootDir;
    private final long maxDraftBytes;
    private final Map<String, StoredMeta> index = new LinkedHashMap<>(64, 0.75f, true);
    // Bare digests are explicit archive pins and legacy records without a known owner.
    // They cannot safely be assigned to the first desk that happens to reuse their bytes.
    private final Set<String> archivePins = new HashSet<>();
    private final Map<UUID, String> publishedByDesk = new LinkedHashMap<>();
    private final Set<String> pinnedHashes = new HashSet<>();
    private final Set<String> decoded = new HashSet<>();
    private boolean pinsReadable = true;
    private long totalBytes;

    public LandmarkPhotoStore(Path rootDir, long maxDraftBytes) {
        this.rootDir = rootDir;
        this.maxDraftBytes = Math.max(LandmarkPhotoSpec.MAX_PHOTO_BYTES * 2L, maxDraftBytes);
        loadPinned();
        scanExisting();
    }

    private synchronized void loadPinned() {
        Path file = rootDir.resolve(PINNED_FILE);
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            pinsReadable = false;
            return;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int split = line.indexOf(' ');
                String norm = LandmarkPhotoSpec.normalizeSha256(line.substring(split + 1));
                if (!LandmarkPhotoSpec.isValidSha256(norm)) continue;
                if (split < 0) {
                    archivePins.add(norm);
                } else {
                    try {
                        publishedByDesk.put(UUID.fromString(line.substring(0, split)), norm);
                    } catch (IllegalArgumentException invalid) {
                        // Preserve a valid digest even if its owner cannot be recovered.
                        archivePins.add(norm);
                    }
                }
            }
            rebuildPins();
        } catch (IOException unreadable) {
            pinsReadable = false;
            System.getLogger(LandmarkPhotoStore.class.getName())
                    .log(
                            System.Logger.Level.WARNING,
                            "Unable to read landmark references. Photo writes and eviction paused.",
                            unreadable);
        }
    }

    private void persistPinned() {
        if (!pinsReadable) return;
        try {
            Files.createDirectories(rootDir);
            Path target = rootDir.resolve(PINNED_FILE);
            Path tmp = Files.createTempFile(rootDir, PINNED_FILE + ".", ".tmp");
            try {
                List<String> sorted = new ArrayList<>(archivePins);
                publishedByDesk.forEach((id, sha) -> sorted.add(id + " " + sha));
                sorted.sort(String::compareTo);
                Files.write(tmp, sorted, StandardCharsets.UTF_8);
                try {
                    Files.move(
                            tmp,
                            target,
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException failed) {
            pinsReadable = false;
            System.getLogger(LandmarkPhotoStore.class.getName())
                    .log(
                            System.Logger.Level.WARNING,
                            "Unable to persist landmark references. Photo writes and eviction paused.",
                            failed);
        }
    }

    private void rebuildPins() {
        pinnedHashes.clear();
        pinnedHashes.addAll(archivePins);
        pinnedHashes.addAll(publishedByDesk.values());
    }

    private void referencesChanged() {
        rebuildPins();
        persistPinned();
        evictIfNeeded();
    }

    /** Idempotent per desk. A shared image stays live until its final reference is released. */
    public synchronized void published(UUID deskId, String sha256) {
        String norm = LandmarkPhotoSpec.normalizeSha256(sha256);
        if (deskId == null || !LandmarkPhotoSpec.isValidSha256(norm)) return;
        if (!norm.equals(publishedByDesk.put(deskId, norm))) referencesChanged();
    }

    public synchronized void withdrawn(UUID deskId) {
        if (deskId != null && publishedByDesk.remove(deskId) != null) referencesChanged();
    }

    /** Explicit archive reference, including the legacy plain-hash file format. */
    public synchronized void pin(String sha256) {
        String norm = LandmarkPhotoSpec.normalizeSha256(sha256);
        if (LandmarkPhotoSpec.isValidSha256(norm) && archivePins.add(norm)) referencesChanged();
    }

    public synchronized void unpin(String sha256) {
        if (archivePins.remove(LandmarkPhotoSpec.normalizeSha256(sha256))) referencesChanged();
    }

    public synchronized boolean isPinned(String sha256) {
        String norm = LandmarkPhotoSpec.normalizeSha256(sha256);
        return !norm.isEmpty() && pinnedHashes.contains(norm);
    }

    private synchronized void scanExisting() {
        if (!Files.isDirectory(rootDir)) {
            return;
        }
        List<StoredMeta> discovered = new ArrayList<>();
        try (var stream = Files.list(rootDir)) {
            for (Path file : stream.toList()) {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                String name = file.getFileName().toString();
                if (!name.endsWith(".jpg")) {
                    continue;
                }
                String mime = LandmarkPhotoSpec.MIME_JPEG;
                String stem = name.substring(0, name.length() - 4);
                if (!LandmarkPhotoSpec.isValidSha256(stem)) {
                    continue;
                }
                long size = Files.size(file);
                if (size < LandmarkPhotoSpec.MIN_PHOTO_BYTES
                        || size > LandmarkPhotoSpec.MAX_PHOTO_BYTES) {
                    continue;
                }
                long mtime = Files.getLastModifiedTime(file).toMillis();
                discovered.add(new StoredMeta(stem, mime, (int) size, mtime));
            }
        } catch (IOException ignored) {
            return;
        }
        discovered.sort(Comparator.comparingLong(StoredMeta::touchedAtMs));
        for (StoredMeta meta : discovered) {
            index.put(meta.sha256(), meta);
            totalBytes += meta.sizeBytes();
        }
        evictIfNeeded();
    }

    public synchronized boolean has(String sha256, String expectedMime) {
        String norm = LandmarkPhotoSpec.normalizeSha256(sha256);
        StoredMeta meta = index.get(norm);
        if (meta == null
                || (expectedMime != null
                        && !expectedMime.isEmpty()
                        && !meta.mime().equals(expectedMime))) return false;
        if (Files.isRegularFile(filePath(norm, meta.mime()), LinkOption.NOFOLLOW_LINKS))
            return true;
        forget(meta);
        return false;
    }

    /** Metadata hint only. The verification worker checks the actual bytes before binding. */
    synchronized boolean matches(String sha256, String mime, int length) {
        StoredMeta meta = index.get(sha256);
        return meta != null && meta.mime().equals(mime) && meta.sizeBytes() == length;
    }

    private synchronized void forget(StoredMeta meta) {
        if (index.get(meta.sha256()) != meta) return;
        index.remove(meta.sha256());
        decoded.remove(meta.sha256());
        totalBytes = Math.max(0, totalBytes - meta.sizeBytes());
    }

    /** Bounded read. Decode once per digest per process, and always verify bytes read from disk. */
    public Optional<byte[]> readVerified(String sha256) {
        String norm = LandmarkPhotoSpec.normalizeSha256(sha256);
        StoredMeta meta;
        boolean trustedBytes;
        synchronized (this) {
            meta = index.get(norm);
            if (meta == null) return Optional.empty();
            trustedBytes = decoded.contains(norm);
        }
        Path file = filePath(norm, meta.mime());
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(file) != meta.sizeBytes()) {
                forget(meta);
                return Optional.empty();
            }
            byte[] bytes;
            try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                bytes = in.readNBytes(meta.sizeBytes() + 1);
            }
            if (bytes.length != meta.sizeBytes()
                    || !(trustedBytes
                            ? LandmarkPhotoSpec.sha256Hex(bytes).equals(norm)
                            : LandmarkPhotoSpec.verifyEncodedImage(bytes, meta.mime(), norm)
                                    .ok())) {
                forget(meta);
                return Optional.empty();
            }
            synchronized (this) {
                if (index.get(norm) != meta) return Optional.empty();
                decoded.add(norm);
            }
            return Optional.of(bytes);
        } catch (IOException ignored) {
            forget(meta);
            return Optional.empty();
        }
    }

    public Optional<StoredMeta> put(String sha256, String mime, byte[] bytes) throws IOException {
        var result = verifyAndPut(sha256, mime, bytes);
        if (!result.ok()) return Optional.empty();
        synchronized (this) {
            return Optional.ofNullable(index.get(result.sha256()));
        }
    }

    LandmarkPhotoSpec.VerificationResult verifyAndPut(String sha256, String mime, byte[] bytes)
            throws IOException {
        synchronized (this) {
            if (!pinsReadable) throw new IOException("Landmark references unavailable");
        }
        var verified = LandmarkPhotoSpec.verifyEncodedImage(bytes, mime, sha256);
        if (!verified.ok()) return verified;
        String norm = verified.sha256();
        Files.createDirectories(rootDir);
        Path tmp = Files.createTempFile(rootDir, norm + ".", ".tmp");
        Path target = filePath(norm, mime);
        try {
            Files.write(tmp, bytes);
            synchronized (this) {
                // A named file may have been truncated or edited; verified input repairs it.
                try {
                    Files.move(
                            tmp,
                            target,
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                }
                StoredMeta stored =
                        new StoredMeta(norm, mime, bytes.length, System.currentTimeMillis());
                StoredMeta existing = index.put(norm, stored);
                totalBytes += bytes.length - (existing == null ? 0 : existing.sizeBytes());
                decoded.add(norm);
                evictIfNeeded();
                return verified;
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public synchronized long totalBytes() {
        return totalBytes;
    }

    public synchronized int count() {
        return index.size();
    }

    private void evictIfNeeded() {
        if (!pinsReadable || totalBytes <= maxDraftBytes) return;
        long draftBytes = 0;
        for (StoredMeta entry : index.values()) {
            if (!pinnedHashes.contains(entry.sha256())) draftBytes += entry.sizeBytes();
        }
        var it = index.entrySet().iterator();
        while (draftBytes > maxDraftBytes && it.hasNext()) {
            StoredMeta oldest = it.next().getValue();
            if (pinnedHashes.contains(oldest.sha256())) continue;
            try {
                Files.deleteIfExists(filePath(oldest.sha256(), oldest.mime()));
                it.remove();
                decoded.remove(oldest.sha256());
                totalBytes -= oldest.sizeBytes();
                draftBytes -= oldest.sizeBytes();
            } catch (IOException ignored) {
                // Retain accounting for failed removals and retry on the next pass.
                // Do not evict the newest drafts just because older files are locked.
                return;
            }
        }
    }

    private Path filePath(String sha256, String mime) {
        return rootDir.resolve(sha256 + "." + LandmarkPhotoSpec.extensionForMime(mime));
    }
}
