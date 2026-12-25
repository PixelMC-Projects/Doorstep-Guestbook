package cn.pixelmc.doorstepguestbook.client.camera;

import static cn.pixelmc.doorstepguestbook.client.camera.CameraDeskArt.*;
import static cn.pixelmc.doorstepguestbook.client.camera.CameraDeskArt.Action.NONE;

import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Box;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraOverlay.Cuts;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraOverlay.Strips;
import cn.pixelmc.doorstepguestbook.client.guide.DoorstepGuideBridge;
import cn.pixelmc.doorstepguestbook.client.landmark.LandmarkDeskThumbnail;
import java.awt.Graphics2D;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Binds the owner stationery to physical pixels. Only immutable snapshots cross to the raster worker.
 * The input transform is the inverse of the last presented frame. Nothing beneath this spread is live.
 */
public final class LandmarkDeskView implements AutoCloseable, Sink {
    private final boolean dark = LandmarkCameraHud.preference("prefersDark", true);
    private final boolean reduced = DoorstepGuideBridge.reducedMotion();
    private final Strips base = new Strips("owner_paper", 1);
    private final Strips thumb = new Strips("owner_photo", 1);
    private final LandmarkCameraOverlay shade = new LandmarkCameraOverlay("owner_shade");
    private final LandmarkCameraOverlay caretPlate = new LandmarkCameraOverlay("owner_caret");
    private final Letter[] lines = new Letter[3];
    private final Map<String, Piece> pieces = new LinkedHashMap<>();
    private Placement place;
    private float prepared;
    private boolean ready, hasPrint;
    private Info paintedCommit;
    private Guide paintedGuide;
    private Info shown;
    private Guide help;
    private Action pressed = NONE, keyboard = NONE, hot = NONE;
    private long entered, blink, stamped, lastFrame, opening;
    private Box caret;

    private String previewId = "";

    private record PartKey(float density, Object paint) {}

    private static final class Piece {
        final Strips layers;
        int generation;
        PartKey wanted;
        boolean current;

        Piece(String id) {
            layers = new Strips("owner_" + id, 1);
        }
    }

    private int generation;
    private boolean dirty = true;

    private static Placement current(int guiWidth, int guiHeight) {
        var target = Minecraft.getInstance().getMainRenderTarget();
        return Placement.fit(
                Math.max(1, target.width),
                Math.max(1, target.height),
                Math.max(1, guiWidth),
                Math.max(1, guiHeight));
    }

    public void prepare() {
        CameraRoll.warm();
        warm(current(1, 1).density());
    }

    private void warm(float density) {
        if (density == prepared) return;
        prepared = density;
        boolean night = dark;
        base.prepare(
                density,
                () ->
                        new Cuts(
                                raster(PAGE, density, g -> CameraDeskArt.base(g, night)),
                                PAGE,
                                new Box[] {PAGE}));
        dirty = true;
    }

    /** Decoder output is owned by the slot until presented; replacing or closing frees late results. */
    public void decode(String sha, byte[] jpeg) {
        if (sha.isEmpty() || sha.equals(previewId)) return;
        clearPhoto();
        previewId = sha;
        thumb.prepare(
                sha,
                () -> {
                    try {
                        return new Cuts(
                                LandmarkDeskThumbnail.decode(jpeg), PHOTO, new Box[] {PHOTO});
                    } catch (IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                });
    }

    public Photo photo(String sha) {
        if (!sha.equals(previewId) || sha.isEmpty()) return Photo.LOADING;
        if (thumb.failed(sha)) return Photo.FAILED;
        return thumb.ready(sha) ? Photo.ATTACHED : Photo.LOADING;
    }

    public void clearPhoto() {
        thumb.close();
        previewId = "";
        hasPrint = false;
        dirty = true;
    }

    @Override
    public void part(String id, Box b, Object identity, Consumer<Graphics2D> paint) {
        Piece piece = pieces.computeIfAbsent(id, Piece::new);
        piece.generation = generation;
        float density = place.density();
        PartKey key = new PartKey(density, identity);
        if (key.equals(piece.wanted)) return;
        piece.wanted = key;
        piece.current = false;
        piece.layers.prepare(key, () -> new Cuts(raster(b, density, paint), b, new Box[] {b}));
    }

    @Override
    public void image(Box photo) {
        hasPrint = true;
    }

    @Override
    public void cursor(Box box) {
        caret = box;
    }

    public void render(
            GuiGraphics gui,
            int mx,
            int my,
            long now,
            Info info,
            Guide guide,
            Ink title,
            Ink message,
            Ink sign) {
        Placement p = current(gui.guiWidth(), gui.guiHeight());
        warm(p.density());
        if (!p.equals(place)) {
            place = p;
            pressed = NONE;
            dirty = true;
        }
        if (opening == 0) opening = now;
        if (!base.ready(prepared)) {
            waiting(gui, p, now, false);
            return;
        }
        if (!enabled(keyboard, info, guide)) keyboard = NONE;
        if (!enabled(pressed, info, guide)) pressed = NONE;
        if (!Objects.equals(info, shown) || !Objects.equals(guide, help)) {
            if (shown != null && !shown.stamp().equals(info.stamp())) stamped = now;
            shown = info;
            help = guide;
            dirty = true;
        }
        refreshLine(0, title, now);
        refreshLine(1, message, now);
        refreshLine(2, sign, now);
        Action option = keyboard != NONE ? keyboard : at(mx, my);
        if (hot != option) {
            hot = option;
            dirty = true;
        }
        if (dirty) {
            generation++;
            hasPrint = false;
            caret = null;
            content(this, info, dark, lines, guide, hot, pressed);
            dirty = false;
        }
        boolean complete = true;
        // Bound cold uploads. The high-resolution paper, thumbnail and small controls are
        // independent.
        int uploads = 0;
        for (Piece piece : pieces.values()) {
            if (piece.generation != generation || piece.current) continue;
            if (uploads < 4 && piece.layers.ready(piece.wanted)) {
                piece.current = true;
                uploads++;
            } else complete = false;
        }
        if (!ready && !complete) {
            waiting(gui, p, now, true);
            return;
        }
        if (!ready) {
            ready = true;
            entered = now;
        }
        if (pieces.get("commit").current) paintedCommit = shown;
        if (pieces.get("note").current) paintedGuide = help;
        lastFrame = now;
        shade.refresh(dark, () -> CameraPrint.shade(dark));
        if (caret != null)
            caretPlate.refresh(
                    dark,
                    () ->
                            LandmarkCameraArt.layer(
                                    2,
                                    20,
                                    g -> {
                                        g.setColor(
                                                CameraPaper.c(CameraPaper.colors(dark).accent()));
                                        g.fillRect(0, 0, 2, 20);
                                    }));
        float opacity = ease(now - entered, 180);
        LandmarkCameraOverlay.begin(gui, p.width(), p.height());
        try {
            shade.draw(gui, 0, 0, p.width(), p.height(), .65f + .35f * opacity);
            gui.pose().translate(p.x(), p.y(), 0);
            gui.pose().scale(p.scale(), p.scale(), 1);
            float alpha = .3f + .7f * opacity;
            base.draw(gui, alpha);
            for (var entry : pieces.entrySet()) {
                Piece piece = entry.getValue();
                if (piece.generation != generation) continue;
                // Never show an old warning, photo placeholder or destructive label as a live
                // target.
                if (!piece.current && entry.getKey().equals("still")) continue;
                float a = alpha;
                if (entry.getKey().equals("note")
                        && stamped > 0
                        && guide.step() == null
                        && !guide.invite()
                        && guide.feedback().isEmpty()) {
                    a *= .6f + .4f * ease(now - stamped, 160);
                }
                piece.layers.draw(gui, a);
            }
            if (hasPrint) thumb.draw(gui, alpha);
            if (caret != null
                    && pieces.get("field" + focused()).current
                    && (reduced || (now - blink) % 1040 < 580)) caretPlate.draw(gui, caret, alpha);
        } finally {
            LandmarkCameraOverlay.end(gui);
        }
    }

    private void waiting(GuiGraphics gui, Placement p, long now, boolean hasPaper) {
        // Keep one continuous matte while the cold layers arrive. No invisible controls are live.
        shade.refresh(dark, () -> CameraPrint.shade(dark));
        float t = ease(now - opening, 170);
        LandmarkCameraOverlay.begin(gui, p.width(), p.height());
        try {
            shade.draw(gui, 0, 0, p.width(), p.height(), .56f + .14f * t);
            if (hasPaper) {
                gui.pose().translate(p.x(), p.y(), 0);
                gui.pose().scale(p.scale(), p.scale(), 1);
                base.draw(gui, .3f * t);
            }
        } finally {
            LandmarkCameraOverlay.end(gui);
        }
    }

    private float ease(long elapsed, int duration) {
        if (reduced) return 1;
        float t = Math.max(0, Math.min(1, elapsed / (float) duration));
        return 1 - (1 - t) * (1 - t) * (1 - t);
    }

    private int focused() {
        for (int i = 0; i < 3; i++) if (lines[i].ink.focused()) return i;
        return -1;
    }

    private Letter refreshLine(int index, Ink ink, long now) {
        Letter last = lines[index];
        if (last == null || !last.ink.equals(ink)) {

            lines[index] = new Letter(index, ink, -1);
            if (ink.focused()) blink = now;
            dirty = true;
        }
        return lines[index];
    }

    private Action at(double x, double y) {
        if (place == null || shown == null) return NONE;
        return hit(shown, help, place.localX(x), place.localY(y));
    }

    public boolean displayed(Action a, Info info, Guide guide) {
        if (!ready || !Objects.equals(shown, info) || !enabled(a, info, guide)) return false;
        return switch (a) {
            case PRIMARY, SECONDARY -> info.equals(paintedCommit);
            case GUIDE, DISMISS, SKIP -> guide.equals(paintedGuide);
            default -> true;
        };
    }

    public Action press(double x, double y) {
        keyboard = NONE;
        dirty = true;
        // Hover rasters may still be finishing. The captured action is revalidated on release.
        return pressed = ready ? at(x, y) : NONE;
    }

    public Action release(double x, double y) {
        Action was = pressed;
        pressed = NONE;
        dirty = true;
        if (!ready || at(x, y) != was) return NONE;

        return was;
    }

    public Action drag() {
        return pressed;
    }

    public void pointerMoved() {
        keyboard = NONE;
    }

    public void resetInput() {
        keyboard = pressed = NONE;
        dirty = true;
    }

    public Action tab(boolean reverse, Action focus) {
        if (!ready) return NONE;
        keyboard = next(shown, help, keyboard == NONE ? focus : keyboard, reverse);
        return keyboard;
    }

    public Action keyboard() {
        return ready && enabled(keyboard, shown, help) ? keyboard : NONE;
    }

    public int position(int field, double x, double y, Ink ink) {
        Box b = FIELDS[field];
        return refreshLine(field, ink, lastFrame)
                .indexAt(place.localX(x) - b.x(), place.localY(y) - b.y());
    }

    public int lineMove(int field, Ink ink, int step, boolean edge) {
        Letter line = refreshLine(field, ink, lastFrame);
        return edge ? line.rowEdge(step > 0) : line.vertical(step);
    }

    public void scroll(double x, double y, double amount) {
        if (!ready || at(x, y) != Action.MESSAGE || amount == 0) return;
        Letter msg = lines[1];
        int first = Math.max(0, Math.min(msg.lines.size() - 3, msg.first + (amount < 0 ? 1 : -1)));
        if (first != msg.first) {
            lines[1] = new Letter(1, msg.ink, first);
            dirty = true;
        }
    }

    @Override
    public void close() {
        clearPhoto();
        base.close();
        shade.close();
        caretPlate.close();
        for (Piece piece : pieces.values()) piece.layers.close();
        pieces.clear();
        java.util.Arrays.fill(lines, null);
        place = null;
        prepared = 0;
        ready = false;
        shown = paintedCommit = null;
        help = paintedGuide = null;
        caret = null;
        entered = stamped = opening = 0;
        hot = NONE;
        resetInput();
    }
}
