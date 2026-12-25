package cn.pixelmc.doorstepguestbook.client.landmark;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraClientBridge;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkNetwork;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoDownloadService;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkPhotoSpec;

import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Optional client-side static photo fetcher for PlayerHub and Doorstep-Guestbook UI.
 *
 * <p>Contract (designed for zero hard cross-mod dependency via optional reflection):
 *
 * <ul>
 *   <li>{@link #request(String, String, String, Consumer)} checks the bounded in-memory public
 *       cache immediately (zero disk I/O on render thread), coalesces concurrent off-thread disk
 *       lookups by SHA-256, and falls back to an authorization-gated chunked download on cache
 *       miss.
 *   <li>All disk directory scanning, disk reads/writes/deletes, and full ImageIO verification run
 *       off the render thread on a dedicated bounded daemon worker while delivering callbacks on
 *       the main thread.
 *   <li>{@link #clearPending()} aborts all in-flight disk lookups, downloads, and verifications
 *       (invoking every waiting callback with {@code new byte[0]} on the main thread), bumps the
 *       session epoch so late completions never resurrect stale bytes across disconnect/server
 *       switches, and clears ephemeral private owner previews.
 *   <li>Private owner previews NEVER enter the public disk cache.
 *   <li>When the optional channel is inactive or not negotiated, no packet is sent and the receiver
 *       immediately gets {@code new byte[0]} on the main thread.
 * </ul>
 */
@Mod.EventBusSubscriber(modid = DoorstepGuestbookMod.MOD_ID, value = Dist.CLIENT)
public final class LandmarkClientPhotos {
    public static final long REQUEST_TIMEOUT_MS = 12_000L;
    private static final int MAX_PRIVATE_PREVIEW_ENTRIES = 8;
    private static final byte[] EMPTY = new byte[0];

    public interface Transport {
        boolean isChannelActive();

        void sendDownloadRequest(
                UUID requestId,
                byte mode,
                String archiveId,
                String targetId,
                String expectedSha256);

        void runOnMainThread(Runnable task);
    }

    private record PublicWaiter(String archiveId, String landmarkId, Consumer<byte[]> receiver) {}

    private static final class PendingDiskLookup {
        final String normSha;
        final long epoch;
        final LandmarkClientPhotoCache cache;
        final long cacheToken;
        final long startedAtMs;
        final List<PublicWaiter> waiters = new ArrayList<>();
        boolean resolved;

        PendingDiskLookup(
                String normSha,
                long epoch,
                LandmarkClientPhotoCache cache,
                long cacheToken,
                long startedAtMs,
                PublicWaiter firstWaiter) {
            this.normSha = normSha;
            this.epoch = epoch;
            this.cache = cache;
            this.cacheToken = cacheToken;
            this.startedAtMs = startedAtMs;
            this.waiters.add(firstWaiter);
        }
    }

    private static final class PendingDownload {
        final UUID requestId;
        final String dedupKey;
        final byte mode;
        final String expectedSha256;
        final long epoch;
        final LandmarkClientPhotoCache cache;
        final long cacheToken;
        final long ownerToken;
        final long startedAtMs;
        final List<Consumer<byte[]>> receivers = new ArrayList<>();
        boolean metaReceived;
        int totalBytes;
        int chunkCount;
        byte[][] chunks;
        int receivedChunks;
        long lastActivityAtMs;

        PendingDownload(
                UUID requestId,
                String dedupKey,
                byte mode,
                String expectedSha256,
                long epoch,
                LandmarkClientPhotoCache cache,
                long cacheToken,
                long ownerToken,
                long nowMs,
                Consumer<byte[]> firstReceiver) {
            this.requestId = requestId;
            this.dedupKey = dedupKey;
            this.mode = mode;
            this.expectedSha256 = expectedSha256;
            this.epoch = epoch;
            this.cache = cache;
            this.cacheToken = cacheToken;
            this.ownerToken = ownerToken;
            this.startedAtMs = nowMs;
            this.lastActivityAtMs = nowMs;
            if (firstReceiver != null) {
                this.receivers.add(firstReceiver);
            }
        }
    }

    private static final class PendingVerify {
        final String dedupKey;
        final byte mode;
        final String expectedSha256;
        final long epoch;
        final LandmarkClientPhotoCache cache;
        final long cacheToken;
        final long ownerToken;
        final long startedAtMs;
        final byte[] assembled;
        final List<Consumer<byte[]>> receivers;
        boolean resolved;

        PendingVerify(PendingDownload src, byte[] assembled, long startedAtMs) {
            this.dedupKey = src.dedupKey;
            this.mode = src.mode;
            this.expectedSha256 = src.expectedSha256;
            this.epoch = src.epoch;
            this.cache = src.cache;
            this.cacheToken = src.cacheToken;
            this.ownerToken = src.ownerToken;
            this.startedAtMs = startedAtMs;
            this.assembled = assembled;
            this.receivers = new ArrayList<>(src.receivers);
        }
    }

    private static final Transport DEFAULT_TRANSPORT =
            new Transport() {
                @Override
                public boolean isChannelActive() {
                    return LandmarkNetwork.isServerChannelPresent()
                            && LandmarkCameraClientBridge.capabilities().negotiated();
                }

                @Override
                public void sendDownloadRequest(
                        UUID requestId,
                        byte mode,
                        String archiveId,
                        String targetId,
                        String expectedSha256) {
                    LandmarkNetwork.sendToServer(
                            new LandmarkNetwork.C2SPhotoDownloadRequestPacket(
                                    requestId, mode, archiveId, targetId, expectedSha256));
                }

                @Override
                public void runOnMainThread(Runnable task) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc == null || mc.isSameThread()) {
                        task.run();
                    } else {
                        mc.execute(task);
                    }
                }
            };

    private static final Executor DEFAULT_CACHE_IO_EXECUTOR =
            Executors.newSingleThreadExecutor(
                    r -> {
                        Thread t = new Thread(r, "doorstep-photo-cache-io");
                        t.setDaemon(true);
                        return t;
                    });

    /**
     * All live disk lookups (including lookups superseded by invalidate+re-request) for
     * timeout/clear.
     */
    private static final Set<PendingDiskLookup> ALL_PENDING_DISK_LOOKUPS = new HashSet<>();

    /** Coalescing index pointing to the latest active lookup for a given SHA-256. */
    private static final Map<String, PendingDiskLookup> PENDING_DISK_BY_HASH = new HashMap<>();

    private static final Map<UUID, PendingDownload> PENDING_BY_ID = new HashMap<>();
    private static final Map<String, PendingDownload> PENDING_BY_KEY = new HashMap<>();
    private static final List<PendingVerify> PENDING_VERIFIES = new ArrayList<>();
    private static final Map<String, Long> OWNER_INVALIDATION_GEN = new HashMap<>();
    // Strictly ephemeral in-memory previews for unpublished owner desks (never persisted to public
    // cache).
    private static final Map<String, byte[]> PRIVATE_PREVIEWS =
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                    return size() > MAX_PRIVATE_PREVIEW_ENTRIES;
                }
            };

    private static final AtomicLong SESSION_EPOCH = new AtomicLong(1L);
    private static volatile Transport transport = DEFAULT_TRANSPORT;
    private static volatile LongSupplier clockMs = System::currentTimeMillis;
    private static volatile Executor cacheIoExecutor = DEFAULT_CACHE_IO_EXECUTOR;
    private static LandmarkClientPhotoCache scopedCache;
    private static String activeScopeFolder = "";
    private static int tickCounter;

    private LandmarkClientPhotos() {}

    private static String validShaOrEmpty(String raw) {
        String norm = LandmarkPhotoSpec.normalizeSha256(raw);
        return LandmarkPhotoSpec.isValidSha256(norm) ? norm : "";
    }

    private static long ownerToken(String normSha) {
        return OWNER_INVALIDATION_GEN.getOrDefault(normSha, 0L);
    }

    private static LandmarkClientPhotoCache cacheForCurrentScope() {
        String scope = LandmarkClientScope.resolveCurrentScopeFolder();
        synchronized (LandmarkClientPhotos.class) {
            if (scopedCache != null && scope.equals(activeScopeFolder)) {
                return scopedCache;
            }
            Path dir = null;
            try {
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.gameDirectory != null) {
                    dir =
                            LandmarkClientScope.resolveScopedCacheDir(
                                    mc.gameDirectory.toPath(), scope);
                }
            } catch (Throwable ignored) {
                dir = null;
            }
            // Constructor performs zero disk I/O (lazy scan runs on cacheIoExecutor).
            scopedCache =
                    new LandmarkClientPhotoCache(
                            dir,
                            LandmarkClientPhotoCache.DEFAULT_MAX_DISK_BYTES,
                            LandmarkClientPhotoCache.DEFAULT_MAX_MEM_BYTES,
                            clockMs);
            activeScopeFolder = scope;
            return scopedCache;
        }
    }

    /**
     * Public/archived landmark photo request API for PlayerHub and native UI callers.
     *
     * <p>Checks the in-memory cache first (zero disk I/O), then coalesces off-thread disk lookup +
     * verification by hash, and falls back to an authorization-gated chunked download on miss.
     * Always invokes {@code receiver} on the main thread with verified JPEG bytes or {@code new
     * byte[0]}.
     */
    public static void request(
            String archiveId, String landmarkId, String expectedSha256, Consumer<byte[]> receiver) {
        if (receiver == null) {
            return;
        }
        String normSha = validShaOrEmpty(expectedSha256);
        if (archiveId == null
                || archiveId.isBlank()
                || landmarkId == null
                || landmarkId.isBlank()
                || normSha.isEmpty()) {
            deliverMainThread(receiver, EMPTY);
            return;
        }

        LandmarkClientPhotoCache cache = cacheForCurrentScope();

        // 1. Render-thread-safe memory-only fast hit (zero disk I/O, zero ImageIO decode).
        Optional<byte[]> memHit = cache.getMemoryVerified(normSha);
        if (memHit.isPresent()) {
            deliverMainThread(receiver, memHit.get());
            return;
        }

        // 2. Coalesce concurrent disk lookups by hash off the render thread.
        String trimmedArchive = archiveId.trim();
        String trimmedLandmark = landmarkId.trim();
        PublicWaiter waiter = new PublicWaiter(trimmedArchive, trimmedLandmark, receiver);
        PendingDiskLookup lookupToRun = null;
        Transport tx = transport;
        Executor io = cacheIoExecutor;

        synchronized (LandmarkClientPhotos.class) {
            long epoch = SESSION_EPOCH.get();
            long currentToken = cache.currentToken(normSha);
            PendingDiskLookup existing = PENDING_DISK_BY_HASH.get(normSha);
            if (existing != null
                    && !existing.resolved
                    && existing.epoch == epoch
                    && existing.cache == cache
                    && existing.cacheToken == currentToken) {
                existing.waiters.add(waiter);
                return;
            }
            lookupToRun =
                    new PendingDiskLookup(
                            normSha, epoch, cache, currentToken, clockMs.getAsLong(), waiter);
            ALL_PENDING_DISK_LOOKUPS.add(lookupToRun);
            PENDING_DISK_BY_HASH.put(normSha, lookupToRun);
        }

        final PendingDiskLookup submitted = lookupToRun;
        try {
            io.execute(() -> runDiskLookupOffThread(submitted, tx));
        } catch (RuntimeException rejected) {
            completeDiskLookupOnMainThread(submitted, Optional.empty(), tx);
        }
    }

    private static void runDiskLookupOffThread(PendingDiskLookup lookup, Transport tx) {
        Optional<byte[]> diskHit = Optional.empty();
        try {
            boolean stale;
            synchronized (LandmarkClientPhotos.class) {
                stale =
                        lookup.resolved
                                || lookup.epoch != SESSION_EPOCH.get()
                                || lookup.cache.currentToken(lookup.normSha) != lookup.cacheToken;
            }
            if (!stale) {
                // Lock-free epoch guard checked inside cache locks so disconnect/switch can NEVER
                // resurrect stale entries into memory or touch mtime.
                diskHit =
                        lookup.cache.getDiskVerifiedIfUnchanged(
                                lookup.normSha,
                                lookup.cacheToken,
                                () -> lookup.epoch == SESSION_EPOCH.get());
            }
        } catch (Throwable ignored) {
            diskHit = Optional.empty();
        }
        final Optional<byte[]> result = diskHit;
        tx.runOnMainThread(() -> completeDiskLookupOnMainThread(lookup, result, tx));
    }

    private static void completeDiskLookupOnMainThread(
            PendingDiskLookup lookup, Optional<byte[]> diskHit, Transport tx) {
        List<PublicWaiter> waiters;
        boolean validSession;
        boolean invalidatedMidFlight;
        synchronized (LandmarkClientPhotos.class) {
            if (lookup.resolved) {
                return;
            }
            lookup.resolved = true;
            ALL_PENDING_DISK_LOOKUPS.remove(lookup);
            if (PENDING_DISK_BY_HASH.get(lookup.normSha) == lookup) {
                PENDING_DISK_BY_HASH.remove(lookup.normSha);
            }
            waiters = new ArrayList<>(lookup.waiters);
            lookup.waiters.clear();
            validSession = lookup.epoch == SESSION_EPOCH.get();
            invalidatedMidFlight = lookup.cache.currentToken(lookup.normSha) != lookup.cacheToken;
        }

        if (!validSession || invalidatedMidFlight) {
            for (PublicWaiter w : waiters) {
                w.receiver().accept(EMPTY);
            }
            return;
        }

        if (diskHit.isPresent()) {
            byte[] bytes = diskHit.get();
            for (PublicWaiter w : waiters) {
                w.receiver().accept(bytes.clone());
            }
            return;
        }

        // Genuine disk cache miss -> fall back to authorization-gated chunked download.
        if (!tx.isChannelActive()) {
            for (PublicWaiter w : waiters) {
                w.receiver().accept(EMPTY);
            }
            return;
        }
        for (PublicWaiter w : waiters) {
            String dedupKey = "pub:" + w.archiveId() + ":" + w.landmarkId() + ":" + lookup.normSha;
            startOrJoinDownload(
                    tx,
                    dedupKey,
                    LandmarkPhotoDownloadService.MODE_PUBLIC_LANDMARK,
                    w.archiveId(),
                    w.landmarkId(),
                    lookup.normSha,
                    lookup.epoch,
                    lookup.cache,
                    lookup.cacheToken,
                    0L,
                    w.receiver());
        }
    }

    /**
     * Owner-only preview request for a desk (works even before public landmark registration). Never
     * writes to the public disk cache so unpublished photos never leak across sessions.
     */
    public static void requestOwnerPreview(
            UUID deskId, String expectedSha256, Consumer<byte[]> receiver) {
        if (receiver == null) {
            return;
        }
        String normSha = validShaOrEmpty(expectedSha256);
        if (deskId == null || normSha.isEmpty()) {
            deliverMainThread(receiver, EMPTY);
            return;
        }
        String privKey = deskId + ":" + normSha;
        long epoch;
        long ownTok;
        synchronized (LandmarkClientPhotos.class) {
            byte[] mem = PRIVATE_PREVIEWS.get(privKey);
            if (mem != null && LandmarkPhotoSpec.sha256Hex(mem).equals(normSha)) {
                deliverMainThread(receiver, mem.clone());
                return;
            }
            epoch = SESSION_EPOCH.get();
            ownTok = ownerToken(normSha);
        }
        Transport tx = transport;
        if (!tx.isChannelActive()) {
            deliverMainThread(receiver, EMPTY);
            return;
        }
        String dedupKey = "own:" + privKey;
        startOrJoinDownload(
                tx,
                dedupKey,
                LandmarkPhotoDownloadService.MODE_OWNER_DESK,
                "",
                deskId.toString(),
                normSha,
                epoch,
                null,
                -1L,
                ownTok,
                receiver);
    }

    /**
     * Caches a freshly captured/committed owner photo strictly in ephemeral owner preview memory.
     */
    public static synchronized void rememberOwnerPreview(
            UUID deskId, String sha256, byte[] jpegBytes) {
        String norm = validShaOrEmpty(sha256);
        if (deskId == null || norm.isEmpty() || jpegBytes == null || jpegBytes.length == 0) {
            return;
        }
        if (LandmarkPhotoSpec.sha256Hex(jpegBytes).equals(norm)) {
            PRIVATE_PREVIEWS.put(deskId + ":" + norm, jpegBytes.clone());
        }
    }

    /**
     * Evicts a photo hash from both public cache and private preview cache (called on landmark
     * withdraw, privacy hide, or desk removal so revoked photos are never served from stale cache
     * or resurrected by in-flight async reads/downloads).
     */
    public static void invalidateCached(String sha256) {
        String norm = validShaOrEmpty(sha256);
        if (norm.isEmpty()) {
            return;
        }
        LandmarkClientPhotoCache cache = cacheForCurrentScope();
        LandmarkClientPhotoCache.DeleteTicket deleteTicket;
        Executor io;
        synchronized (LandmarkClientPhotos.class) {
            OWNER_INVALIDATION_GEN.merge(norm, 1L, Long::sum);
            PRIVATE_PREVIEWS.keySet().removeIf(k -> k.endsWith(":" + norm));
            deleteTicket = cache.invalidateMemoryAndReserveDiskDelete(norm);
            io = cacheIoExecutor;
        }
        if (deleteTicket != null) {
            try {
                io.execute(() -> cache.deleteDiskFileIfToken(deleteTicket));
            } catch (RuntimeException ignored) {
                cache.deleteDiskFileIfToken(deleteTicket);
            }
        }
    }

    /**
     * Cancels all pending disk lookups, downloads, and verifications (notifying every waiting
     * receiver with {@code new byte[0]} on the main thread), bumps the session epoch, resets the
     * active scope cache handle on disconnect/server switch, and clears ephemeral private previews.
     */
    public static void clearPending() {
        List<Consumer<byte[]>> toFail = new ArrayList<>();
        synchronized (LandmarkClientPhotos.class) {
            SESSION_EPOCH.incrementAndGet();
            for (PendingDiskLookup lookup : ALL_PENDING_DISK_LOOKUPS) {
                if (!lookup.resolved) {
                    lookup.resolved = true;
                    for (PublicWaiter w : lookup.waiters) {
                        toFail.add(w.receiver());
                    }
                    lookup.waiters.clear();
                }
            }
            ALL_PENDING_DISK_LOOKUPS.clear();
            PENDING_DISK_BY_HASH.clear();

            for (PendingDownload pending : PENDING_BY_ID.values()) {
                toFail.addAll(pending.receivers);
            }
            PENDING_BY_ID.clear();
            PENDING_BY_KEY.clear();

            for (PendingVerify pv : PENDING_VERIFIES) {
                if (!pv.resolved) {
                    pv.resolved = true;
                    toFail.addAll(pv.receivers);
                }
            }
            PENDING_VERIFIES.clear();

            PRIVATE_PREVIEWS.clear();
            scopedCache = null;
            activeScopeFolder = "";
        }
        for (Consumer<byte[]> receiver : toFail) {
            deliverMainThread(receiver, EMPTY);
        }
    }

    private static void startOrJoinDownload(
            Transport tx,
            String dedupKey,
            byte mode,
            String archiveId,
            String targetId,
            String normSha,
            long epoch,
            LandmarkClientPhotoCache cache,
            long cacheToken,
            long ownerToken,
            Consumer<byte[]> receiver) {
        UUID newReqId = null;
        synchronized (LandmarkClientPhotos.class) {
            long currentEpoch = SESSION_EPOCH.get();
            if (epoch != currentEpoch) {
                // Disconnected or switched server before starting download.
                deliverMainThread(receiver, EMPTY);
                return;
            }
            PendingDownload existing = PENDING_BY_KEY.get(dedupKey);
            if (existing != null
                    && existing.epoch == currentEpoch
                    && existing.cacheToken == cacheToken
                    && existing.ownerToken == ownerToken) {
                existing.receivers.add(receiver);
                return;
            }
            newReqId = UUID.randomUUID();
            PendingDownload created =
                    new PendingDownload(
                            newReqId,
                            dedupKey,
                            mode,
                            normSha,
                            epoch,
                            cache,
                            cacheToken,
                            ownerToken,
                            clockMs.getAsLong(),
                            receiver);
            PENDING_BY_ID.put(newReqId, created);
            PENDING_BY_KEY.put(dedupKey, created);
        }
        tx.sendDownloadRequest(newReqId, mode, archiveId, targetId, normSha);
    }

    public static void onDownloadMeta(LandmarkNetwork.S2CPhotoDownloadMetaPacket msg) {
        onDownloadMeta(
                msg.requestId(),
                msg.ok(),
                msg.totalBytes(),
                msg.chunkCount(),
                msg.sha256(),
                msg.mime(),
                msg.errorCode());
    }

    public static void onDownloadMeta(
            UUID requestId,
            boolean ok,
            int totalBytes,
            int chunkCount,
            String sha256,
            String mime,
            String errorCode) {
        List<Consumer<byte[]>> failReceivers = null;
        synchronized (LandmarkClientPhotos.class) {
            PendingDownload pending = PENDING_BY_ID.get(requestId);
            if (pending == null) {
                return;
            }
            String norm = validShaOrEmpty(sha256);
            boolean validMeta =
                    ok
                            && totalBytes >= LandmarkPhotoSpec.MIN_PHOTO_BYTES
                            && totalBytes <= LandmarkPhotoSpec.MAX_PHOTO_BYTES
                            && chunkCount >= 1
                            && chunkCount <= LandmarkPhotoSpec.MAX_CHUNK_COUNT
                            && pending.expectedSha256.equals(norm)
                            && LandmarkPhotoSpec.MIME_JPEG.equals(mime);
            if (!validMeta) {
                PENDING_BY_ID.remove(requestId);
                if (PENDING_BY_KEY.get(pending.dedupKey) == pending) {
                    PENDING_BY_KEY.remove(pending.dedupKey);
                }
                failReceivers = new ArrayList<>(pending.receivers);
            } else {
                pending.metaReceived = true;
                pending.totalBytes = totalBytes;
                pending.chunkCount = chunkCount;
                pending.chunks = new byte[chunkCount][];
                pending.lastActivityAtMs = clockMs.getAsLong();
            }
        }
        if (failReceivers != null) {
            for (Consumer<byte[]> r : failReceivers) {
                deliverMainThread(r, EMPTY);
            }
        }
    }

    public static void onDownloadChunk(LandmarkNetwork.S2CPhotoDownloadChunkPacket msg) {
        onDownloadChunk(msg.requestId(), msg.chunkIndex(), msg.payload());
    }

    public static void onDownloadChunk(UUID requestId, int chunkIndex, byte[] payload) {
        List<Consumer<byte[]>> failReceivers = null;
        PendingVerify verifyToRun = null;
        Transport tx = transport;
        Executor io = cacheIoExecutor;

        synchronized (LandmarkClientPhotos.class) {
            PendingDownload pending = PENDING_BY_ID.get(requestId);
            if (pending == null) {
                return;
            }
            if (!pending.metaReceived
                    || payload == null
                    || payload.length == 0
                    || payload.length > LandmarkPhotoSpec.CHUNK_SIZE
                    || chunkIndex < 0
                    || chunkIndex >= pending.chunkCount) {
                PENDING_BY_ID.remove(requestId);
                if (PENDING_BY_KEY.get(pending.dedupKey) == pending) {
                    PENDING_BY_KEY.remove(pending.dedupKey);
                }
                failReceivers = new ArrayList<>(pending.receivers);
            } else {
                if (pending.chunks[chunkIndex] == null) {
                    pending.chunks[chunkIndex] = Arrays.copyOf(payload, payload.length);
                    pending.receivedChunks++;
                }
                pending.lastActivityAtMs = clockMs.getAsLong();
                if (pending.receivedChunks == pending.chunkCount) {
                    PENDING_BY_ID.remove(requestId);
                    if (PENDING_BY_KEY.get(pending.dedupKey) == pending) {
                        PENDING_BY_KEY.remove(pending.dedupKey);
                    }
                    byte[] assembled = assemble(pending.chunks, pending.totalBytes);
                    if (assembled == null) {
                        failReceivers = new ArrayList<>(pending.receivers);
                    } else {
                        verifyToRun = new PendingVerify(pending, assembled, clockMs.getAsLong());
                        PENDING_VERIFIES.add(verifyToRun);
                    }
                }
            }
        }

        if (failReceivers != null) {
            for (Consumer<byte[]> r : failReceivers) {
                deliverMainThread(r, EMPTY);
            }
            return;
        }
        if (verifyToRun != null) {
            final PendingVerify submitted = verifyToRun;
            try {
                io.execute(() -> runVerifyAndStoreOffThread(submitted, tx));
            } catch (RuntimeException rejected) {
                completeVerifyOnMainThread(submitted, false, false);
            }
        }
    }

    private static void runVerifyAndStoreOffThread(PendingVerify pv, Transport tx) {
        boolean verified = false;
        boolean storedPublic = false;
        try {
            boolean stale;
            synchronized (LandmarkClientPhotos.class) {
                stale =
                        pv.resolved
                                || pv.epoch != SESSION_EPOCH.get()
                                || (pv.mode == LandmarkPhotoDownloadService.MODE_PUBLIC_LANDMARK
                                        && pv.cache != null
                                        && pv.cache.currentToken(pv.expectedSha256)
                                                != pv.cacheToken)
                                || (pv.mode == LandmarkPhotoDownloadService.MODE_OWNER_DESK
                                        && ownerToken(pv.expectedSha256) != pv.ownerToken);
            }
            if (!stale) {
                verified =
                        LandmarkPhotoSpec.verifyEncodedImage(
                                        pv.assembled,
                                        LandmarkPhotoSpec.MIME_JPEG,
                                        pv.expectedSha256)
                                .ok();
                if (verified
                        && pv.epoch == SESSION_EPOCH.get()
                        && pv.mode == LandmarkPhotoDownloadService.MODE_PUBLIC_LANDMARK) {
                    storedPublic =
                            pv.cache != null
                                    && pv.cache.putAlreadyVerifiedIfUnchanged(
                                            pv.expectedSha256,
                                            pv.assembled,
                                            pv.cacheToken,
                                            () -> pv.epoch == SESSION_EPOCH.get());
                }
            }
        } catch (Throwable ignored) {
            verified = false;
            storedPublic = false;
        }
        final boolean ok = verified;
        final boolean stored = storedPublic;
        tx.runOnMainThread(() -> completeVerifyOnMainThread(pv, ok, stored));
    }

    private static void completeVerifyOnMainThread(
            PendingVerify pv, boolean verified, boolean storedPublic) {
        List<Consumer<byte[]>> receivers;
        boolean deliverBytes = false;
        synchronized (LandmarkClientPhotos.class) {
            if (pv.resolved) {
                return;
            }
            pv.resolved = true;
            PENDING_VERIFIES.remove(pv);
            receivers = new ArrayList<>(pv.receivers);
            if (verified && pv.epoch == SESSION_EPOCH.get()) {
                if (pv.mode == LandmarkPhotoDownloadService.MODE_PUBLIC_LANDMARK) {
                    deliverBytes =
                            storedPublic
                                    && pv.cache != null
                                    && pv.cache.currentToken(pv.expectedSha256) == pv.cacheToken;
                } else if (pv.mode == LandmarkPhotoDownloadService.MODE_OWNER_DESK
                        && ownerToken(pv.expectedSha256) == pv.ownerToken) {
                    if (pv.dedupKey.startsWith("own:")) {
                        PRIVATE_PREVIEWS.put(pv.dedupKey.substring(4), pv.assembled.clone());
                    }
                    deliverBytes = true;
                }
            }
        }
        for (Consumer<byte[]> r : receivers) {
            r.accept(deliverBytes ? pv.assembled.clone() : EMPTY);
        }
    }

    public static void tickTimeouts(long nowMs) {
        List<Consumer<byte[]>> timedOut = new ArrayList<>();
        synchronized (LandmarkClientPhotos.class) {
            Iterator<PendingDiskLookup> diskIt = ALL_PENDING_DISK_LOOKUPS.iterator();
            while (diskIt.hasNext()) {
                PendingDiskLookup lookup = diskIt.next();
                if (!lookup.resolved && nowMs - lookup.startedAtMs >= REQUEST_TIMEOUT_MS) {
                    lookup.resolved = true;
                    diskIt.remove();
                    if (PENDING_DISK_BY_HASH.get(lookup.normSha) == lookup) {
                        PENDING_DISK_BY_HASH.remove(lookup.normSha);
                    }
                    for (PublicWaiter w : lookup.waiters) {
                        timedOut.add(w.receiver());
                    }
                    lookup.waiters.clear();
                }
            }

            Iterator<Map.Entry<UUID, PendingDownload>> it = PENDING_BY_ID.entrySet().iterator();
            while (it.hasNext()) {
                PendingDownload pending = it.next().getValue();
                if (nowMs - pending.lastActivityAtMs >= REQUEST_TIMEOUT_MS) {
                    it.remove();
                    if (PENDING_BY_KEY.get(pending.dedupKey) == pending) {
                        PENDING_BY_KEY.remove(pending.dedupKey);
                    }
                    timedOut.addAll(pending.receivers);
                }
            }

            Iterator<PendingVerify> verifyIt = PENDING_VERIFIES.iterator();
            while (verifyIt.hasNext()) {
                PendingVerify pv = verifyIt.next();
                if (!pv.resolved && nowMs - pv.startedAtMs >= REQUEST_TIMEOUT_MS) {
                    pv.resolved = true;
                    verifyIt.remove();
                    timedOut.addAll(pv.receivers);
                }
            }
        }
        for (Consumer<byte[]> r : timedOut) {
            deliverMainThread(r, EMPTY);
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if ((++tickCounter % 20) == 0) {
            tickTimeouts(clockMs.getAsLong());
        }
    }

    private static byte[] assemble(byte[][] chunks, int expectedBytes) {
        int sum = 0;
        for (byte[] part : chunks) {
            if (part == null) return null;
            sum += part.length;
        }
        if (sum != expectedBytes) {
            return null;
        }
        byte[] out = new byte[expectedBytes];
        int offset = 0;
        for (byte[] part : chunks) {
            System.arraycopy(part, 0, out, offset, part.length);
            offset += part.length;
        }
        return out;
    }

    private static void deliverMainThread(Consumer<byte[]> receiver, byte[] bytes) {
        transport.runOnMainThread(() -> receiver.accept(bytes));
    }
}
