package cn.pixelmc.doorstepguestbook.landmark;

import cn.pixelmc.doorstepguestbook.landmark.LandmarkManagerBridge.MutationResult;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * Keep the Manager mutation order and the local references identical for one desk. Two different
 * desks never wait for each other's HTTP responses.
 */
public final class LandmarkPublicationQueue {
    private final Map<UUID, CompletableFuture<Void>> tails = new HashMap<>();
    private final LandmarkPhotoStore store;
    private final Executor main;
    private final Executor io;

    public LandmarkPublicationQueue(LandmarkPhotoStore store, Executor main, Executor io) {
        this.store = store;
        this.main = main;
        this.io = io;
    }

    private <T> CompletableFuture<T> enqueue(UUID desk, Supplier<CompletableFuture<T>> action) {
        var done = new CompletableFuture<Void>();
        CompletableFuture<Void> preceding;
        synchronized (tails) {
            preceding = tails.put(desk, done);
        }
        if (preceding == null) preceding = CompletableFuture.completedFuture(null);
        return preceding
                .thenComposeAsync(nothing -> action.get(), main)
                .whenComplete(
                        (ignored, err) -> {
                            synchronized (tails) {
                                tails.remove(desk, done);
                            }
                            done.complete(null);
                        });
    }

    public CompletableFuture<LandmarkManagerBridge.OwnerDesksResult> ownerState(
            UUID desk, UUID owner) {
        return enqueue(desk, () -> LandmarkManagerBridge.fetchOwnerDesks(owner));
    }

    public CompletableFuture<MutationResult> mutate(
            UUID desk, UUID owner, Supplier<CompletableFuture<MutationResult>> write) {
        return enqueue(
                desk,
                () ->
                        write.get()
                                .thenCompose(
                                        result ->
                                                LandmarkManagerBridge.recoverMutation(
                                                        desk, owner, result))
                                .thenApplyAsync(
                                        result -> {
                                            if (result.ok()) {
                                                if (result.registered()
                                                        && !result.photoSha256().isEmpty()) {
                                                    store.published(desk, result.photoSha256());
                                                } else {
                                                    store.withdrawn(desk);
                                                }
                                            }
                                            return result;
                                        },
                                        io));
    }

    public CompletableFuture<Void> retake(
            UUID desk, UUID owner, String sha, String mime, long timestamp) {
        return enqueue(
                desk,
                () ->
                        LandmarkManagerBridge.updatePhoto(desk, owner, sha, mime, timestamp)
                                .thenAcceptAsync(
                                        updated -> {
                                            // No attachment is created by a private retake on a
                                            // text-only landmark.
                                            if (Boolean.TRUE.equals(updated))
                                                store.published(desk, sha);
                                        },
                                        io));
    }

    public CompletableFuture<Void> remove(UUID desk, String reason) {
        return enqueue(
                desk,
                () ->
                        LandmarkManagerBridge.notifyDeskRemoved(desk, reason)
                                .thenRunAsync(() -> store.withdrawn(desk), io));
    }
}
