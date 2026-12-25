package cn.pixelmc.doorstepguestbook.client.camera;

import java.util.Objects;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The renderer never waits on the AWT rasterizer. Each slot keeps one active request and at most
 * one replacement (the latest size/content). Ticket changes and closing invalidate late results.
 * All uploads and releases of GPU objects stay on the Minecraft thread.
 */
final class CameraRoll {
    private static final ThreadPoolExecutor WORKER =
            new ThreadPoolExecutor(
                    0,
                    1,
                    15,
                    TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(),
                    r -> {
                        Thread t = new Thread(r, "PixelMC photo paper");
                        t.setDaemon(true);
                        t.setPriority(Thread.NORM_PRIORITY - 1);
                        return t;
                    });
    private static final AtomicBoolean STARTED = new AtomicBoolean();

    private CameraRoll() {}

    static void warm() {
        if (STARTED.compareAndSet(false, true))
            WORKER.execute(
                    () -> {
                        // Only immutable local assets, no access to a world or player.
                        var image =
                                LandmarkCameraArt.layer(
                                        160,
                                        100,
                                        g -> {
                                            CameraPaper.paper(
                                                    g,
                                                    CameraPaper.round(0, 0, 160, 100, 3),
                                                    CameraPaper.CREAM,
                                                    CameraPaper.BRASS);
                                            CameraPaper.title(
                                                    g, "旅人地标", 10, 17, 16, CameraPaper.INK, 0, 120);
                                            CameraPaper.text(
                                                    g, "快门", 10, 46, 14, CameraPaper.INK, 0, 80);
                                            CameraPaper.mono(
                                                    g, "8:5", 10, 80, 13, CameraPaper.INK, 0, 80);
                                            CameraPaper.stamp(g, "snow", 120, 55, 50, .1);
                                        });
                        image.flush();
                    });
    }

    private record Request<T>(Object key, Supplier<T> source) {}

    static final class Slot<T> implements AutoCloseable {
        private final Consumer<T> release;
        private Request<T> pending;
        private Object key;
        private boolean running;
        private T ready;
        private RuntimeException failure;

        Slot(Consumer<T> release) {
            this.release = release;
        }

        synchronized void request(Object next, Supplier<T> source) {
            Objects.requireNonNull(next);
            if (next.equals(key)) return;
            clear();
            key = next;
            pending = new Request<>(next, source);
            if (!running) {
                running = true;
                WORKER.execute(this::process);
            }
        }

        private void process() {
            Request<T> req;
            synchronized (this) {
                req = pending;
                if (req == null) {
                    running = false;
                    return;
                }
            }
            T item = null;
            RuntimeException problem = null;
            try {
                item = Objects.requireNonNull(req.source.get());
            } catch (RuntimeException ex) {
                problem = ex;
            } finally {
                synchronized (this) {
                    if (req == pending) {
                        ready = item;
                        failure = problem;
                        pending = null;
                    } else if (item != null) release.accept(item);
                    running = pending != null;
                    if (running) WORKER.execute(this::process);
                }
            }
        }

        synchronized T take(Object wanted) {
            if (!Objects.equals(wanted, key)) return null;
            if (failure != null) throw failure;
            T item = ready;
            ready = null;
            return item;
        }

        synchronized boolean failed(Object wanted) {
            return Objects.equals(wanted, key) && failure != null;
        }

        private void clear() {
            pending = null;
            key = null;
            failure = null;
            if (ready != null) release.accept(ready);
            ready = null;
        }

        @Override
        public synchronized void close() {
            clear();
        }
    }
}
