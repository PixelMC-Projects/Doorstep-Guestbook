package cn.pixelmc.doorstepguestbook.client.camera;

import static cn.pixelmc.doorstepguestbook.client.camera.CameraPaper.*;
import static cn.pixelmc.doorstepguestbook.client.camera.CameraDeskArt.Action.*;

import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Box;
import cn.pixelmc.doorstepguestbook.client.guide.LandmarkGuideState.Step;
import cn.pixelmc.doorstepguestbook.client.landmark.LandmarkOwnerSession;
import java.awt.*;
import java.awt.font.FontRenderContext;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Owner-only winter stationery. Coordinates are shared by the painter, keyboard and hit testing. */
public final class CameraDeskArt {
    static final int WIDTH = 1120, HEIGHT = 666;
    static final Box PAGE = new Box(0, 0, WIDTH, HEIGHT),
            NAV = new Box(37, 2, 1046, 43),
            PHOTO = new Box(638, 130, 384, 240),
            MARKS = new Box(605, 433, 450, 100),
            SHUTTER = new Box(605, 386, 450, 46),
            FOOT = new Box(605, 542, 450, 78),
            NOTE = new Box(62, 479, 456, 132),
            BADGE = new Box(604, 70, 452, 43);
    static final Box[] FIELDS = {
        new Box(68, 161, 443, 80), new Box(68, 253, 443, 128), new Box(68, 396, 443, 80)
    };
    static final String[] LABELS = {"地标名称", "邀约寄语", "附近传石 / 路标"};
    static final String[] EMPTY = {"如：北坡雪驿、樱桥茶寮", "写一句给路过旅人的邀约…", "可选，附近传石名称或路标"};
    private static final Font FONT = FACE.deriveFont(16.5f);
    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);
    private static final int LEADING = 27;

    private CameraDeskArt() {}

    public enum Photo {
        NONE,
        HIDDEN,
        LOADING,
        FAILED,
        ATTACHED
    }

    public enum Action {
        NONE,
        BACK,
        ENTRIES,
        HELP,
        CLOSE,
        TITLE,
        MESSAGE,
        SIGN,
        CAMERA,
        ATTACH,
        SNOW,
        CHERRY,
        COAST,
        WHEAT,
        MOSS,
        STAR,
        PRIMARY,
        SECONDARY,
        GUIDE,
        SKIP,
        DISMISS;

        public int field() {
            return ordinal() >= TITLE.ordinal() && ordinal() <= SIGN.ordinal()
                    ? ordinal() - TITLE.ordinal()
                    : -1;
        }

        public int mark() {
            return ordinal() >= SNOW.ordinal() && ordinal() <= STAR.ordinal()
                    ? ordinal() - SNOW.ordinal()
                    : -1;
        }
    }

    private static final Action[] ACTIONS = Action.values();
    static final Action[] STAMP_KEYS = {SNOW, CHERRY, COAST, WHEAT, MOSS, STAR};
    static final Action[] INPUTS = {TITLE, MESSAGE, SIGN};

    public record Info(
            String location,
            String entries,
            boolean camera,
            boolean readOnly,
            boolean registered,
            int used,
            int limit,
            String stamp,
            Photo photo,
            boolean withdraw,
            boolean guideEligible) {
        boolean hasPhoto() {
            return photo != Photo.NONE;
        }

        boolean attached() {
            return hasPhoto() && photo != Photo.HIDDEN;
        }

        boolean full() {
            return !registered && used >= limit;
        }
    }

    public record Ink(String text, int cursor, int start, int end, boolean focused) {
        /** Manager's 24/60/24 limits count Unicode code points, not UTF-16 code units. */
        public static String fitInsertion(
                String value, int start, int end, String text, int limit) {
            int free =
                    Math.max(
                            0,
                            limit
                                    - value.codePointCount(0, start)
                                    - value.codePointCount(end, value.length()));
            if (free == 0) return "";
            return text.length() <= free || text.codePointCount(0, text.length()) <= free
                    ? text
                    : text.substring(0, text.offsetByCodePoints(0, free));
        }

        public static int stop(String text, int from, int target) {
            int n = Math.max(0, Math.min(text.length(), target));
            if (n > 0
                    && n < text.length()
                    && Character.isSurrogatePair(text.charAt(n - 1), text.charAt(n)))
                n += n < from ? -1 : 1;
            return n;
        }
    }

    public record Guide(
            int index, Step step, boolean last, boolean invite, String feedback, boolean error) {
        public boolean active() {
            return step != null;
        }

        boolean visible() {
            return active() || invite;
        }
    }

    record Key(Object a, Object b, Object c, Object d) {}

    public static Box zone(Action id, Info data) {
        if (id.field() >= 0) return FIELDS[id.field()];
        if (id.mark() >= 0) return new Box(608 + id.mark() * 75, 437, 69, 91);
        return switch (id) {
            case BACK -> new Box(38, 3, 103, 41);
            case ENTRIES -> new Box(153, 3, 127, 41);
            case HELP -> new Box(986, 3, 43, 41);
            case CLOSE -> new Box(1041, 3, 41, 41);
            case CAMERA -> new Box(609, 388, data.hasPhoto() ? 275 : 442, 42);
            case ATTACH -> new Box(895, 388, 156, 42);
            case PRIMARY ->
                    new Box(data.registered ? 784 : 609, 560, data.registered ? 267 : 442, 49);
            case SECONDARY -> new Box(609, 560, 158, 49);
            case GUIDE -> new Box(406, 568, 95, 32);
            case SKIP -> new Box(331, 568, 65, 32);
            case DISMISS -> new Box(478, 481, 32, 32);
            default -> new Box(0, 0, 0, 0);
        };
    }

    public static boolean enabled(Action a, Info d, Guide guide) {
        if (d.withdraw && a != BACK && a != ENTRIES && a != CLOSE && a != PRIMARY && a != SECONDARY)
            return false;
        return switch (a) {
            case NONE -> false;
            case BACK, ENTRIES, CLOSE -> true;
            case GUIDE, SKIP, DISMISS ->
                    guide.visible() && d.guideEligible && !d.withdraw && guide.feedback.isBlank();
            case HELP -> d.guideEligible && !d.withdraw;
            case CAMERA -> !d.readOnly && d.camera;
            case ATTACH -> !d.readOnly && d.hasPhoto();
            case SECONDARY -> !d.readOnly && d.registered;
            case PRIMARY -> !d.readOnly && !d.full();
            default -> !d.readOnly;
        };
    }

    static Action hit(Info info, Guide guide, double x, double y) {
        if (PHOTO.contains(x, y) && enabled(CAMERA, info, guide)) return CAMERA;
        for (Action a : ACTIONS)
            if (enabled(a, info, guide) && zone(a, info).contains(x, y)) return a;
        return NONE;
    }

    static final Action[] ORDER = {
        TITLE, MESSAGE, SIGN, CAMERA, ATTACH, SNOW, CHERRY, COAST, WHEAT, MOSS, STAR, PRIMARY,
        SECONDARY, GUIDE, SKIP, DISMISS, HELP, BACK, ENTRIES, CLOSE
    };

    static Action next(Info d, Guide guide, Action current, boolean backwards) {
        int n = ORDER.length;
        int at = backwards ? 0 : -1;
        for (int i = 0; i < n; i++)
            if (ORDER[i] == current) {
                at = i;
                break;
            }
        for (int k = 1; k <= n; k++) {
            Action option = ORDER[Math.floorMod(at + (backwards ? -k : k), n)];
            if (enabled(option, d, guide)) return option;
        }
        return NONE;
    }

    record Placement(
            int width,
            int height,
            int guiWidth,
            int guiHeight,
            float scale,
            int x,
            int y,
            float density) {
        static Placement fit(int w, int h, int gw, int gh) {
            float s = Math.max(.01f, Math.min(w / (WIDTH + 60f), h / (HEIGHT + 40f)));
            return new Placement(
                    w,
                    h,
                    gw,
                    gh,
                    s,
                    Math.round((w - WIDTH * s) * .5f),
                    Math.round((h - HEIGHT * s) * .5f),
                    Math.min(2, Math.max(1, (float) Math.ceil(s * 4) / 4)));
        }

        double localX(double mx) {
            return (mx * width / guiWidth - x) / scale;
        }

        double localY(double my) {
            return (my * height / guiHeight - y) / scale;
        }
    }

    // Letter layout is independent of the game font: a clicked glyph and the caret use the
    // same fractional advances that drawString uses, including non-BMP characters.
    static final class Letter {
        record Row(int start, int end, double[] advance) {
            double x(int at) {
                return advance[Math.max(0, Math.min(at - start, advance.length - 1))];
            }
        }

        final List<Row> lines = new ArrayList<>();
        final int index, caret, first;
        final String text;
        final double scroll;
        final Ink ink;

        Letter(int index, Ink ink, int scrollRows) {
            this.index = index;
            this.ink = ink;
            text = ink.text;
            int max = FIELDS[index].width() - 35;
            int a = 0;
            while (a <= text.length()) {
                int b = a;
                while (b < text.length()) {
                    int next = text.offsetByCodePoints(b, 1);
                    if (text.charAt(b) == '\n'
                            || (index == 1
                                    && b > a
                                    && FONT.getStringBounds(text, a, next, FRC).getWidth() > max))
                        break;
                    b = next;
                }
                double[] widths = new double[b - a + 1];
                for (int pos = a; pos < b; ) {
                    int next = text.offsetByCodePoints(pos, 1);
                    widths[next - a] = FONT.getStringBounds(text, a, next, FRC).getWidth();
                    if (next - pos == 2) widths[next - a - 1] = widths[next - a - 2];
                    pos = next;
                }
                lines.add(new Row(a, b, widths));
                if (b >= text.length()) break;
                a = text.charAt(b) == '\n' ? b + 1 : b;
            }
            int row = 0;
            while (row + 1 < lines.size() && lines.get(row + 1).start <= ink.cursor) row++;
            caret = row;
            first =
                    Math.min(
                            Math.max(0, lines.size() - 3),
                            Math.max(0, scrollRows < 0 ? (ink.focused ? row - 2 : 0) : scrollRows));
            scroll =
                    index == 1 || !ink.focused
                            ? 0
                            : Math.max(0, lines.get(caret).x(ink.cursor) - max);
        }

        int y(int row) {
            return (index == 1 ? 50 : 54) + (row - first) * LEADING;
        }

        int indexAt(double x, double y) {
            int row =
                    Math.max(
                            0,
                            Math.min(
                                    lines.size() - 1,
                                    first
                                            + (int)
                                                    Math.round(
                                                            (y - (index == 1 ? 50 : 54))
                                                                    / LEADING)));
            return near(row, x - 14 + scroll);
        }

        int near(int row, double x) {
            Row l = lines.get(Math.max(0, Math.min(row, lines.size() - 1)));
            for (int i = l.start; i < l.end; ) {
                int j = text.offsetByCodePoints(i, 1);
                if (x < .5 * (l.x(i) + l.x(j))) return i;
                i = j;
            }
            return l.end;
        }

        int rowEdge(boolean end) {
            Row line = lines.get(caret);
            return end ? line.end : line.start;
        }

        int vertical(int direction) {
            return near(caret + direction, lines.get(caret).x(ink.cursor));
        }

        Box cursor() {
            if (!ink.focused || caret < first || caret >= first + 3) return null;
            Box b = FIELDS[index];
            return new Box(
                    b.x() + 14 + (int) Math.round(lines.get(caret).x(ink.cursor) - scroll),
                    b.y() + y(caret) - 10,
                    2,
                    20);
        }
    }

    /** All changing parts have independent, small rasters. A hover never rebuilds the paper. */
    interface Sink {
        void part(String name, Box box, Object identity, Consumer<Graphics2D> draw);

        void image(Box photo);

        void cursor(Box caret);
    }

    static BufferedImage raster(Box b, float scale, Consumer<Graphics2D> paint) {
        int w = Math.max(1, Math.round(b.width() * scale)),
                h = Math.max(1, Math.round(b.height() * scale));
        return LandmarkCameraArt.layer(
                w,
                h,
                g -> {
                    g.scale(w / (double) b.width(), h / (double) b.height());
                    g.translate(-b.x(), -b.y());
                    paint.accept(g);
                });
    }

    static void base(Graphics2D g, boolean dark) {
        Colors t = colors(dark);
        // Darken the sky locally for controls even against a bright outdoor scene.
        g.setPaint(new GradientPaint(0, 0, c(0x7711222e), 0, 43, c(0xdd101e2a)));
        g.fill(round(36, 2, 1048, 43, 7));
        pen(g, 0x4ab48c55, .8);
        g.draw(round(36, 2, 1048, 43, 7));
        for (int i = 4; i >= 1; i--) {
            pen(g, 0x26080a11, 8 * i);
            g.draw(round(30, 63, 1060, 574, 10));
        }
        // Binding, stepped paper edges and a linen hinge.
        paper(
                g,
                round(23, 51, 1074, 592, 11),
                dark ? 0xff654435 : 0xffa66b46,
                dark ? 0xff37261f : 0xff73412d);
        pen(g, 0xb3d3a66e, 1.1);
        g.draw(round(28, 56, 1064, 582, 8));
        for (int i = 3; i >= 1; i--) {
            flat(
                    g,
                    dark ? 0xff3c4952 : 0xffcdb688,
                    round(39 - i, 65 + 4 * i, 1042 + 2 * i, 552, 5));
            pen(g, 0x609f7d53, 1);
            g.draw(round(39 - i, 65 + 4 * i, 1042 + 2 * i, 552, 5));
        }
        paper(g, round(37, 60, 1046, 559, 5), t.paper(), t.edge());
        g.setPaint(
                new LinearGradientPaint(
                        510,
                        0,
                        610,
                        0,
                        new float[] {0, .32f, .48f, .5f, .53f, .72f, 1},
                        new Color[] {
                            c(0x001b100c),
                            c(0x0b2b130b),
                            c(0x2d2a160b),
                            c(0x8428150c),
                            c(0x331f1715),
                            c(0x10201915),
                            c(0x001b100c)
                        }));
        g.fillRect(510, 60, 100, 559);
        pen(g, t.line(), 1.1);
        for (int cy = 84; cy < 615; cy += 35) {
            dot(g, 558, cy, 1.8);
            dot(g, 562, cy + 16, 1.8);
            g.draw(new QuadCurve2D.Double(558, cy, 565, cy + 8, 562, cy + 16));
        }
        // Red ribbon and a foil lens mark, both tucked neatly into the left margin.
        flat(g, 0xff994031, poly(68, 59, 103, 59, 103, 129, 85.5, 118, 68, 129));
        pen(g, 0x9df9d9ad, .9);
        path(g, 72, 60, 72, 120, 85.5, 112, 99, 120, 99, 60);
        aperture(g, 85.5, 89, 12, CREAM);
        title(g, "旅人地标登记", 123, 97, 25, t.ink(), 0, 297);
        hairline(g, 68, 510, 150, t.line());
        hairline(g, 606, 1054, 116, t.line());
        hairline(g, 608, 1054, 541, t.line());
        postalEdge(g, 68, 605, 445, dark);
        // Warm corners and a lower sheet peeking out under the photograph.
        flat(g, 0x49160b07, round(630, 125, 405, 260, 2));
        paper(g, round(628, 121, 404, 258, 2), 0xfffff8e0, 0xffe5d6b3);
        pen(g, 0x997c5c3a, .9);
        g.draw(round(637, 129, 386, 242, 1.2));
        for (int k : new int[] {-1, 1})
            at(
                    g,
                    k < 0 ? 628 : 1032,
                    122,
                    1,
                    q -> {
                        q.scale(-k, 1);
                        flat(q, 0xff987244, poly(-3, -3, 25, -3, -3, 25));
                        pen(q, 0xfff8d199, 1);
                        rule(q, 0, 18, 18, 0);
                    });
    }

    private static void target(Graphics2D g, Box b, Colors t) {
        double x = b.x() + 2, y = b.y() + 1, X = b.right() - 2, Y = b.bottom() - 1;
        pen(g, t.accent(), 2.5);
        path(g, x, y + 10, x, y, x + 13, y);
        path(g, X - 13, y, X, y, X, y + 10);
        path(g, x, Y - 10, x, Y, x + 13, Y);
        path(g, X - 13, Y, X, Y, X, Y - 10);
    }

    static void content(
            Sink sink,
            Info d,
            boolean dark,
            Letter[] fields,
            Guide guide,
            Action hover,
            Action pressed) {
        Colors t = colors(dark);
        int step =
                guide.active() && d.guideEligible && !d.withdraw && guide.feedback.isBlank()
                        ? guide.index
                        : -1;
        Action h = hover == null ? NONE : hover;
        int picked = Math.max(0, STAMPS.indexOf(d.stamp));
        Action navHit = h == CLOSE || h == BACK || h == ENTRIES || h == HELP ? h : NONE;
        sink.part(
                "nav",
                NAV,
                new Key(d.entries, d.guideEligible && !d.withdraw, navHit, pressed == navHit),
                g -> {
                    for (Action a : new Action[] {BACK, ENTRIES, HELP, CLOSE}) {
                        if (a == HELP && (!d.guideEligible || d.withdraw)) continue;
                        Box box = zone(a, d);
                        double x = box.x(), y = box.y() + 20;
                        boolean active = navHit == a;
                        int fc = active ? BRASS : CREAM;
                        if (active)
                            flat(
                                    g,
                                    pressed == a ? 0x50f5c485 : 0x28ffedbe,
                                    round(x, box.y() + 3, box.width(), 35, 5));
                        if (a == CLOSE) {
                            pen(g, fc, 1.9);
                            rule(g, x + 14, y - 6, x + 26, y + 6);
                            rule(g, x + 14, y + 6, x + 26, y - 6);
                        } else if (a == HELP) {
                            pen(g, fc, 1.2);
                            ring(g, x + 21, y, 11.5);
                            text(g, "?", x + 21, y, 16, fc, .5, 20);
                        } else if (a == BACK) {
                            escape(g, x + 18, y, 18, fc);
                            text(g, "扉页", x + 40, y, 15.8, fc, 0, 60);
                        } else text(g, d.entries, x + 8, y, 15.5, fc, 0, 106);
                    }
                    pen(g, 0x65f6deb3, 1);
                    rule(g, 140, 16, 140, 31);
                    title(g, "地标", 560, 23, 16.4, CREAM, .5, 90);
                    hairline(g, 433, 519, 23, 0x98edcd90);
                    hairline(g, 601, 687, 23, 0x98edcd90);
                });
        sink.part(
                "place",
                new Box(116, 115, 399, 32),
                d.location,
                g -> {
                    pin(g, 130, 130, 15, t.accent());
                    text(g, d.location, 148, 130, 14.5, t.dim(), 0, 355);
                });
        sink.part(
                "badge",
                BADGE,
                new Key(d.registered, d.readOnly, d.used, d.limit),
                g -> {
                    title(g, "寄往冬日驿站", 608, 93, 20, t.ink(), 0, 202);
                    String status = d.readOnly ? "只读封存" : d.registered ? "已登记地标" : "尚未登记";
                    text(g, status, 928, 94, 14.4, t.dim(), 1, 120);
                    pen(g, t.line(), 1);
                    rule(g, 941, 86, 941, 101);
                    text(
                            g,
                            "名额 " + d.used + " / " + d.limit,
                            1051,
                            94,
                            14.4,
                            d.full() ? t.danger() : t.accent(),
                            1,
                            103);
                });
        for (int i = 0; i < 3; i++) {
            Letter letter = fields[i];
            boolean hot = h == INPUTS[i];
            sink.part(
                    "field" + i,
                    FIELDS[i],
                    new Key(letter.ink, letter.first, hot && !d.readOnly, step == 1),
                    g -> {
                        field(g, letter, t, hot && !d.readOnly);
                        if (step == 1) {
                            var b = FIELDS[letter.index];
                            pen(g, t.accent(), 1.4);
                            rule(g, b.x() + 1, b.y() + 25, b.x() + 70, b.y() + 25);
                        }
                    });
            Box caret = letter.cursor();
            if (caret != null && !d.readOnly) sink.cursor(caret);
        }
        if (d.photo == Photo.ATTACHED) sink.image(PHOTO);
        else
            sink.part(
                    "still",
                    PHOTO,
                    new Key(d.photo, d.stamp, d.camera, null),
                    g -> empty(g, d, dark));
        boolean cam = h == CAMERA, attach = h == ATTACH;
        boolean cameraLive = enabled(CAMERA, d, guide);
        sink.part(
                "camera",
                SHUTTER,
                new Key(
                        d.photo,
                        cameraLive,
                        cam ? CAMERA : attach ? ATTACH : NONE,
                        (pressed == CAMERA || pressed == ATTACH ? 1 : 0) + (step == 0 ? 2 : 0)),
                g -> {
                    drawButton(
                            g,
                            zone(CAMERA, d),
                            !d.camera ? "服务器未启用远程取景" : d.hasPhoto() ? "远程重拍" : "开启远程取景",
                            false,
                            cam,
                            pressed == CAMERA,
                            cameraLive,
                            t,
                            0);
                    if (d.hasPhoto()) {
                        Box b = zone(ATTACH, d);
                        double x = b.x(), cy = b.y() + 21;
                        if (attach)
                            flat(g, tint(t.accent(), 22), round(x, cy - 20, b.width(), 40, 4));
                        text(g, d.attached() ? "附图:开" : "附图:关", x + 22, cy, 15.3, t.ink(), 0, 75);
                        flat(
                                g,
                                d.attached() ? t.button() : tint(t.dim(), 72),
                                round(x + 95, cy - 10, 38, 20, 10));
                        flat(
                                g,
                                d.attached() ? t.label() : t.ink(),
                                circle(x + (d.attached() ? 123 : 105), cy, 7.3));
                    }
                    if (step == 0 && d.camera) target(g, SHUTTER, t);
                });
        boolean markTarget = step == 1 || step == 0 && !d.camera;
        sink.part(
                "marks",
                MARKS,
                new Key(picked, h.mark(), pressed.mark(), markTarget),
                g -> {
                    if (markTarget) target(g, MARKS, t);
                    for (int i = 0; i < 6; i++) {
                        Box b = zone(STAMP_KEYS[i], d);
                        boolean on = i == picked, hot = h.mark() == i;
                        double x = b.x() + b.width() * .5;
                        if (on || hot) {
                            Shape r = round(b.x() + 2, b.y() + 2, b.width() - 4, b.height() - 4, 5);
                            flat(g, tint(t.accent(), on ? 28 : 15), r);
                            pen(g, on ? t.accent() : t.line(), on ? 1.4 : 1);
                            g.draw(r);
                        }
                        stamp(
                                g,
                                STAMPS.get(i),
                                x,
                                b.y() + (pressed.mark() == i ? 37 : hot ? 31 : 34),
                                on ? 47 : 43,
                                on ? -.065 : 0);
                        text(
                                g,
                                LandmarkOwnerSession.stampLabel(STAMPS.get(i)),
                                x,
                                b.y() + 74,
                                13.7,
                                on ? t.accent() : t.dim(),
                                .5,
                                65);
                        if (on) {
                            flat(g, t.button(), circle(x + 22, b.y() + 15, 9));
                            check(g, x + 22, b.y() + 15, 12, t.label());
                        }
                    }
                });
        boolean action = h == PRIMARY || h == SECONDARY;
        sink.part(
                "commit",
                FOOT,
                new Key(d, action ? h : NONE, action && pressed == h, step == 2),
                g -> {
                    if (d.readOnly) {
                        title(g, "当前周目已封存只读", 830, 583, 17.5, t.dim(), .5, 420);
                        return;
                    }
                    if (d.registered)
                        drawButton(
                                g,
                                zone(SECONDARY, d),
                                d.withdraw ? "取消" : "撤下地标",
                                false,
                                h == SECONDARY,
                                pressed == SECONDARY,
                                true,
                                t,
                                -1);
                    String label =
                            d.withdraw
                                    ? "确认撤下"
                                    : d.registered
                                            ? "保存修改"
                                            : d.full()
                                                    ? "已达本档上限（" + d.used + "/" + d.limit + "）"
                                                    : "登记为旅人地标";
                    drawButton(
                            g,
                            zone(PRIMARY, d),
                            label,
                            true,
                            h == PRIMARY,
                            pressed == PRIMARY,
                            !d.full(),
                            t,
                            d.withdraw ? 2 : 1);
                    if (step == 2) target(g, new Box(605, 554, 450, 61), t);
                });
        Action guideHit = h == GUIDE || h == DISMISS || h == SKIP ? h : NONE;
        sink.part(
                "note",
                NOTE,
                new Key(guide, guideHit, d.withdraw, d.stamp),
                g -> note(g, guide, d, t, guideHit));
    }

    private static void field(Graphics2D g, Letter l, Colors t, boolean hot) {
        int i = l.index;
        var b = FIELDS[i];
        var ink = l.ink;
        int label = ink.focused ? t.accent() : t.ink();
        double x = b.x(), y = b.y(), w = b.width();
        title(g, LABELS[i], x + 2, y + 12, 16.5, label, 0, 245);
        int count = l.text.codePointCount(0, l.text.length());
        mono(
                g,
                count + " / " + (i == 1 ? 60 : 24),
                b.right() - 2,
                y + 12,
                12.7,
                ink.focused ? label : t.dim(),
                1,
                90);
        Shape field = round(x + 1, y + 29, w - 2, b.height() - 31, 4);
        flat(g, tint(t.ink(), hot || ink.focused ? 15 : 7), field);
        pen(g, ink.focused ? t.accent() : hot ? t.dim() : t.line(), ink.focused ? 1.5 : .95);
        g.draw(field);
        if (i == 1)
            for (int j = 0; j < 2; j++) dotted(g, x + 14, y + 64 + j * LEADING, w - 28, t.line());
        if (l.text.isEmpty()) {
            text(g, EMPTY[i], x + 14, y + (i == 1 ? 50 : 54), 15.7, t.dim(), 0, w - 28);
            return;
        }
        Shape clip = g.getClip();
        g.clip(round(x + 8, y + 30, w - 16, b.height() - 32, 3));
        g.setFont(FONT);
        for (int k = l.first; k < Math.min(l.first + 3, l.lines.size()); k++) {
            var row = l.lines.get(k);
            double origin = x + 14 - l.scroll;
            double cy = y + l.y(k);
            if (ink.focused && ink.start < row.end && ink.end > row.start)
                flat(
                        g,
                        tint(t.accent(), 66),
                        round(
                                origin + row.x(ink.start),
                                cy - 11,
                                row.x(ink.end) - row.x(ink.start),
                                23,
                                2));
            g.setColor(c(t.ink()));
            g.drawString(
                    l.text.substring(row.start, row.end),
                    (float) origin,
                    (float) (cy - FONT.getStringBounds(l.text, FRC).getCenterY()));
        }
        g.setClip(clip);
        if (l.lines.size() > 3) {
            double step = (b.height() - 49.) / l.lines.size();
            flat(g, t.accent(), round(b.right() - 7, y + 38 + l.first * step, 2.2, 3 * step, 1));
        }
    }

    private static void drawButton(
            Graphics2D g,
            Box b,
            String label,
            boolean primary,
            boolean hot,
            boolean pressed,
            boolean enabled,
            Colors t,
            int icon) {
        Graphics2D q = (Graphics2D) g.create();
        try {
            if (!enabled) q.setComposite(AlphaComposite.SrcOver.derive(.58f));
            double y = b.y() + (pressed ? 2 : 0);
            int color = primary ? t.label() : hot ? t.accent() : t.ink();
            int fill = icon == 2 ? RED : t.button();
            if (icon == 2) color = CREAM;
            Shape button = round(b.x() + 1, y + 1, b.width() - 2, b.height() - 3, 5);
            flat(q, primary ? fill : tint(t.accent(), hot ? 40 : 10), button);
            pen(
                    q,
                    primary ? tint(color, hot ? 205 : 91) : hot ? t.accent() : t.line(),
                    hot ? 1.5 : 1);
            if (primary) q.draw(round(b.x() + 5, y + 5, b.width() - 10, b.height() - 11, 3));
            else q.draw(button);
            double cx = b.x() + b.width() * .5, cy = y + b.height() * .5;
            double span = FACE.deriveFont(16f).getStringBounds(label, FRC).getWidth();
            if (icon == 0) lens(q, cx - span * .5 - 5, cy, 21, color);
            if (icon == 1) check(q, cx - span * .5 - 5, cy, 20, color);
            text(
                    q,
                    label,
                    cx + ((icon == 1 || icon == 0) ? 14 : 0),
                    cy,
                    16,
                    color,
                    .5,
                    b.width() - 36);
        } finally {
            q.dispose();
        }
    }

    private static void empty(Graphics2D g, Info d, boolean night) {
        Box b = PHOTO;
        int x = b.x(), y = b.y(), w = b.width(), h = b.height();
        // A design for a missing photograph, deliberately distinct from player photographs.
        g.clip(new Rectangle(x, y, w, h));
        g.translate(x, y);
        g.setPaint(
                new GradientPaint(
                        0,
                        0,
                        c(night ? 0xff1a2b3f : 0xffc8e1dc),
                        0,
                        h,
                        c(night ? 0xff466569 : 0xffffedcc)));
        g.fillRect(0, 0, w, h);
        int ink = night ? CREAM : INK;
        ridge(g, 12, 194, 348, ink);
        for (int j = 0; j < 2; j++) {
            int tone = j == 0 ? 0xff415a5f : 0xff233a43;
            Path2D hill = new Path2D.Double();
            hill.moveTo(0, 178 + j * 19);
            hill.curveTo(100, 189 + j * 32, 191, 228 + j * 11, 384, 166 + j * 27);
            hill.lineTo(w, h);
            hill.lineTo(0, h);
            hill.closePath();
            flat(g, tint(tone, night ? 162 : 100), hill);
            for (int k = 0; k < 7; k++) {
                pine(g, k * 15 - 4, 184 + j * 21 + k * 2, (70 - k * 7) * (j == 0 ? .85 : 1), tone);
                pine(
                        g,
                        387 - k * 17,
                        171 + j * 27 + k * 5,
                        (65 - k * 6) * (j == 0 ? .74 : 1),
                        tone);
            }
        }
        lens(g, w * .5, 76, 41, ink);
        pen(g, tint(ink, 125), 1);
        star(g, 145, 60, 3.4);
        star(g, 226, 85, 4.5);
        star(g, 245, 44, 2.6);
        String text =
                switch (d.photo) {
                    case FAILED -> "照片暂不可用";
                    case LOADING -> "正在加载实景照片…";
                    case HIDDEN -> "仅印章登记 · 原照草稿仍保留";
                    default -> "暂未附图 · 以「" + LandmarkOwnerSession.stampLabel(d.stamp) + "」印章展示";
                };
        text(g, text, w * .5, 119, 15, ink, .5, w - 34);
    }

    private static void note(Graphics2D g, Guide guide, Info d, Colors t, Action hot) {
        if (d.withdraw) {
            title(g, "确认撤下", 80, 527, 18, t.danger(), 0, 299);
            text(g, "仅从旅人地标册移除，不会删除来客台留言", 80, 565, 15, t.ink(), 0, 411);
            return;
        }
        if (!guide.feedback.isBlank()) {
            int color = guide.error ? t.danger() : t.ink();
            if (!guide.error) check(g, 88, 545, 23, color);
            paragraph(g, guide.feedback, guide.error ? 78 : 112, 534, 381, 15.8, 25, color, 3);
            return;
        }
        if (!guide.visible()) {
            ridge(g, 74, 570, 258, t.accent());
            stamp(g, d.stamp, 451, 548, 79, .13);
            postmark(g, 392, 555, 30, tint(t.accent(), 183));
            return;
        }
        String caption = guide.invite ? "首次登记旅人地标？" : guide.step.title();
        if (guide.active())
            mono(g, "0" + (guide.index + 1) + " / 03", 78, 496, 13.2, t.accent(), 0, 81);
        title(g, caption, guide.active() ? 155 : 78, 496, 16.8, t.accent(), 0, 308);
        String line = guide.invite ? "3 步看清拍照与公开规则" : guide.step.body();
        paragraph(g, line, 78, 521, 426, 14.2, 18, t.ink(), guide.invite ? 1 : 3);
        for (Action id : new Action[] {GUIDE, SKIP, DISMISS}) {
            Box b = zone(id, d);
            double x = b.x() + b.width() * .5, y = b.y() + b.height() * .5;
            boolean active = hot == id;
            if (id == DISMISS) {
                pen(g, active ? t.accent() : t.dim(), 1.65);
                rule(g, x - 4, y - 4, x + 4, y + 4);
                rule(g, x - 4, y + 4, x + 4, y - 4);
            } else {
                if (id == GUIDE || active)
                    flat(
                            g,
                            id == GUIDE ? t.button() : tint(t.accent(), 38),
                            round(b.x(), b.y(), b.width(), b.height(), 4));
                if (id == GUIDE && active) {
                    pen(g, t.label(), 1);
                    g.draw(round(b.x() + 3, b.y() + 3, b.width() - 6, b.height() - 6, 3));
                }
                text(
                        g,
                        id == SKIP ? "跳过" : guide.invite ? "查看" : guide.last ? "知道了" : "下一步",
                        x,
                        y,
                        14,
                        id == GUIDE ? t.label() : t.dim(),
                        .5,
                        b.width() - 4);
            }
        }
    }
}
