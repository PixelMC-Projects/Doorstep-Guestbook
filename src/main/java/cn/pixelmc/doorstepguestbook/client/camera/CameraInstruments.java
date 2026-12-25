package cn.pixelmc.doorstepguestbook.client.camera;

import static cn.pixelmc.doorstepguestbook.client.camera.CameraPaper.*;
import static cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraArt.layer;

import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Box;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Frame;
import cn.pixelmc.doorstepguestbook.client.guide.LandmarkGuideState;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;

/** Viewfinder hardware. No world pixels are read here. Use independent plates for moving parts. */
final class CameraInstruments {
    private CameraInstruments() {}

    private static double scale(Frame f) {
        return LandmarkCameraGeometry.scale(f.viewportW(), f.viewportH());
    }

    private static double barY(Frame f) {
        return f.bottom() + Math.min(38 * scale(f), (f.viewportH() - f.bottom()) * .51);
    }

    private static double headerY(Frame f) {
        return f.y() - Math.min(30 * scale(f), f.y() * .5);
    }

    static Box switchBox(Frame f) {
        double s = scale(f);
        return new Box(
                f.x(),
                (int) Math.round(barY(f) - 19 * s),
                (int) Math.round(139 * s),
                (int) Math.round(38 * s));
    }

    static Box hintBox(Frame f) {
        double s = scale(f);
        int w = (int) Math.min(Math.round(500 * s), f.width() - 34 * s);
        int h = Math.max(1, (int) Math.round(32 * s));
        return new Box(
                f.centerX() - w / 2, f.bottom() - h - (int) Math.round(18 * s), Math.max(1, w), h);
    }

    static BufferedImage finder(
            Frame f, String name, String pos, boolean locked, boolean showHint) {
        var art = base(f, name, pos);
        Graphics2D g = art.createGraphics();
        try {
            g.scale(
                    art.getWidth() / (double) f.viewportW(),
                    art.getHeight() / (double) f.viewportH());
            composite(g, switchBox(f), gridSwitch(f, locked));
            if (showHint) composite(g, hintBox(f), hint(f));
        } finally {
            g.dispose();
        }
        return art;
    }

    private static void composite(Graphics2D g, Box box, BufferedImage part) {
        g.drawImage(part, box.x(), box.y(), box.width(), box.height(), null);
        part.flush();
    }

    static BufferedImage base(Frame f, String name, String pos) {
        int w = f.viewportW(), h = f.viewportH();
        double s = scale(f);
        return layer(
                w,
                h,
                g -> {
                    // The surroundings remain visible during movement. The denser top and bottom
                    // retain label contrast even in snow. Never tint the photographed rectangle.
                    Shape aperture = new Rectangle2D.Double(f.x(), f.y(), f.width(), f.height());
                    var matte = new Area(new Rectangle(0, 0, w, h));
                    matte.subtract(new Area(aperture));
                    g.clip(matte);
                    g.setPaint(
                            new LinearGradientPaint(
                                    0,
                                    f.y() - 1,
                                    0,
                                    f.bottom() + 1,
                                    new float[] {0, .18f, .58f, .83f, 1},
                                    new Color[] {
                                        c(0xe4241610),
                                        c(0x9e291912),
                                        c(0x90261811),
                                        c(0xa422150f),
                                        c(0xe61e120d)
                                    }));
                    g.fillRect(0, 0, w, h);
                    pen(g, 0x2a140a06, 13 * s);
                    g.draw(aperture);
                    pen(g, 0x62160c08, 5 * s);
                    g.draw(aperture);
                    // Two camera body engravings separated from the live image by a narrow brass
                    // lip.
                    if (f.x() > 70 * s) {
                        for (int side : new int[] {-1, 1}) {
                            double edge = side < 0 ? f.x() : f.right();
                            double margin = (side < 0 ? edge : w - edge) / s;
                            at(
                                    g,
                                    edge,
                                    f.centerY(),
                                    s,
                                    t -> {
                                        t.scale(side, 1);
                                        pen(t, 0x59e0be82, .8);
                                        double leg = f.height() * .5 / s;
                                        rule(t, 7, -leg + 21, 7, -31);
                                        rule(t, 7, 31, 7, leg - 21);
                                        pen(t, 0x95fae9bf, 1.12);
                                        path(t, 7, -25, 7, -16, 14, 0, 7, 16, 7, 25);
                                        diamond(t, 7, 0, 2.8, 5.4);
                                        if (margin > 100) {
                                            double rw = Math.min(245, margin - 38);
                                            ridge(t, 18, leg - 14, rw, 0xffe4bc74);
                                            pen(t, 0x68d4a034, .8);
                                            double mx = margin * .5;
                                            star(t, mx - 8, -leg + 43, 4);
                                            star(t, mx, -leg + 35, 2);
                                            star(t, mx + 7, -leg + 49, 1.8);
                                        }
                                    });
                        }
                    }
                    g.setClip(null);
                    edge(g, f, s);
                    at(
                            g,
                            f.centerX(),
                            f.centerY(),
                            s,
                            q -> {
                                for (int k = 0; k < 4; k++) {
                                    pen(q, 0x8b241610, 3.5);
                                    path(q, 8, -13, 15, -13, 15, -7);
                                    pen(q, 0xebfbf3e4, 1.35);
                                    path(q, 8, -13, 15, -13, 15, -7);
                                    q.rotate(Math.PI / 2);
                                }
                                q.setColor(c(0xb3261710));
                                dot(q, 0, 0, 2.9);
                                q.setColor(c(CREAM));
                                dot(q, 0, 0, 1.5);
                            });
                    at(g, f.x(), headerY(f), s, q -> header(q, f.width() / s, name, pos));
                    at(g, f.centerX(), barY(f), s, q -> commands(q, f.width() / s));
                });
    }

    private static void edge(Graphics2D g, Frame f, double s) {
        pen(g, 0xaff8dbab, Math.max(1, s * .88));
        g.draw(new Rectangle2D.Double(f.x() - .5, f.y() - .5, f.width() + 1, f.height() + 1));
        for (int a : new int[] {1, -1})
            for (int b : new int[] {1, -1}) {
                at(
                        g,
                        a > 0 ? f.x() : f.right(),
                        b > 0 ? f.y() : f.bottom(),
                        s,
                        q -> {
                            q.scale(a, b);
                            pen(q, 0x95291f1d, 3.9);
                            path(q, 37, 10, 10, 10, 10, 37);
                            pen(q, CREAM, 1.8);
                            path(q, 37, 10, 10, 10, 10, 37);
                            pen(q, BRASS, 1.45);
                            path(q, -4, 18, -4, -4, 18, -4);
                            pen(q, 0xdff7d599, 1);
                            rule(q, 0, 0, 6, 6);
                            diamond(q, -4, -4, 2.3, 2.3);
                            pen(q, 0xc8f8e0ae, 1.2);
                            diamond(q, 10, 10, 3.1, 3.1);
                        });
            }
    }

    private static void header(Graphics2D q, double w, String name, String pos) {
        // Enamel camera badge and target name. Coordinates always identify the original desk.
        q.setColor(c(0xffa32e32));
        dot(q, 16, 0, 15);
        pen(q, 0xb5ffdfa1, .88);
        ring(q, 16, 0, 13.2);
        aperture(q, 16, 0, 10, CREAM);
        boolean roomy = w >= 735;
        title(q, LandmarkCameraArt.desk(name), 44, 0, 19, CREAM, 0, roomy ? w * .46 - 48 : w - 148);
        if (roomy) {
            pen(q, 0x72f6e3b7, .8);
            rule(q, w / 2 - 54, 0, w / 2 - 14, 0);
            rule(q, w / 2 + 14, 0, w / 2 + 54, 0);
            pen(q, BRASS, .85);
            star(q, w / 2, 0, 7);
            dot(q, w / 2 - 11, 0, 1.05);
            dot(q, w / 2 + 11, 0, 1.05);
            double actual =
                    Math.min(
                            216,
                            NUMBER.deriveFont(13f)
                                            .getStringBounds(pos, q.getFontRenderContext())
                                            .getWidth()
                                    + 20);
            pin(q, w - 108 - actual, 0, 16, BRASS);
            mono(q, pos, w - 90, 0, 13.2, CREAM, 1, actual);
            pen(q, 0x67f6ddab, 1);
            rule(q, w - 75, -7, w - 75, 7);
        }
        pen(q, BRASS, 1.15);
        path(q, w - 57, -2, w - 57, -8, w - 49, -8);
        path(q, w - 10, 8, w - 3, 8, w - 3, 2);
        mono(q, "8:5", w - 30, -.2, 15, CREAM, .5, 46);
    }

    private static void commands(Graphics2D q, double width) {
        boolean wide = width >= 718;
        double half = width * .5;
        if (wide) {
            pen(q, 0x51efce94, .9);
            rule(q, -half + 154, 0, -150, 0);
            diamond(q, -150, 0, 2.8, 2.1);
            rule(q, 150, 0, half - 112, 0);
            diamond(q, 150, 0, 2.8, 2.1);
        }
        // The shutter is the centre of the real crop. Split the shortcut legends around it.
        at(
                q,
                0,
                0,
                wide ? 1 : .86,
                p -> {
                    pen(p, 0x4b060b12, 2.3);
                    ring(p, 0, 1, 26);
                    pen(p, BRASS, 1.12);
                    ring(p, 0, 0, 24);
                    pen(p, 0x90f9da96, .88);
                    for (int i = 0; i < 36; i++) {
                        rule(p, 0, 21.65, 0, i % 3 == 0 ? 19 : 20.4);
                        p.rotate(Math.PI / 18);
                    }
                    p.setPaint(new GradientPaint(0, -19, c(0xfffff7df), 0, 19, c(0xffe7b972)));
                    dot(p, 0, 0, 17.9);
                    aperture(p, 0, 0, 11.4, 0xff533f2b);
                });
        title(q, "快门", -41, 0, 17, CREAM, 1, 58);
        if (wide) {
            pen(q, CREAM, 1.22);
            q.draw(round(41, -10, 13.8, 20, 6.8));
            rule(q, 41, -1, 54.8, -1);
            rule(q, 48, -9, 48, -1);
            flat(q, BRASS, round(42.8, -8, 4.3, 5.7, 1.7));
            text(q, "左键", 62, 0, 14, CREAM, 0, 38);
            pen(q, 0x87ffebbf, 1.05);
            rule(q, 96, 6.5, 101, -6.5);
            key(q, "F", 123, 0, 25, false, CREAM);
        } else {
            text(q, "左键", 33, 0, 14, CREAM, 0, 32);
            key(q, "F", 83, 0, 24, false, CREAM);
        }
        escape(q, half - 91, 0, 17, SILVER);
        text(q, "退出", half - 75, 0, 14.5, CREAM, 0, 34);
        key(q, "Esc", half - 19, 0, 37, false, CREAM);
    }

    static BufferedImage gridSwitch(Frame f, boolean locked) {
        Box b = switchBox(f);
        return layer(
                b.width(),
                b.height(),
                g ->
                        at(
                                g,
                                0,
                                b.height() * .5,
                                scale(f),
                                q -> {
                                    int ink = locked ? BRASS : SILVER;
                                    pen(q, ink, 1.14);
                                    q.draw(round(2, -8, 21, 16, 2.5));
                                    for (int j = 1; j <= 2; j++) {
                                        rule(q, 2 + 7 * j, -7.5, 2 + 7 * j, 7.5);
                                        rule(q, 2.5, -8 + j * 16. / 3, 22.5, -8 + j * 16. / 3);
                                    }
                                    text(q, "三分线", 33, 0, 14.5, locked ? BRASS : CREAM, 0, 55);
                                    key(q, "G", 99, 0, 25, locked, ink);
                                    if (locked) {
                                        pen(q, BRASS, 1.1);
                                        diamond(q, 123, 0, 3.4, 3.4);
                                    }
                                }));
    }

    static BufferedImage hint(Frame f) {
        Box b = hintBox(f);
        return layer(
                b.width(),
                b.height(),
                g ->
                        at(
                                g,
                                b.width() * .5,
                                b.height() * .5,
                                scale(f),
                                q -> {
                                    double half = b.width() * .5 / scale(f);
                                    Shape strip =
                                            poly(
                                                    -half + 12,
                                                    -15,
                                                    half - 12,
                                                    -15,
                                                    half,
                                                    0,
                                                    half - 12,
                                                    15,
                                                    -half + 12,
                                                    15,
                                                    -half,
                                                    0,
                                                    -half + 12,
                                                    -15);
                                    flat(q, 0xeb2b1a13, strip);
                                    pen(q, 0xb8d4a034, 1);
                                    q.draw(strip);
                                    q.setColor(c(BRASS));
                                    star(q, -half + 19, 0, 5);
                                    star(q, half - 19, 0, 5);
                                    text(
                                            q,
                                            LandmarkGuideState.cameraViewfinderHintLine(),
                                            0,
                                            0,
                                            13.8,
                                            CREAM,
                                            .5,
                                            half * 2 - 52);
                                }));
    }

    static BufferedImage ruleStrip(boolean vertical) {
        return layer(
                vertical ? 5 : 2,
                vertical ? 2 : 5,
                g -> {
                    for (int j = 0; j < 2; j++) {
                        pen(g, j == 0 ? 0x5522140d : 0x98fbf3e4, j == 0 ? 2.25 : 1.0);
                        if (vertical) rule(g, 2.5, -1, 2.5, 3);
                        else rule(g, -1, 2.5, 3, 2.5);
                    }
                });
    }

    static BufferedImage grid(Frame f) {
        int w = f.width(), h = f.height();
        return layer(
                w,
                h,
                g -> {
                    var v = ruleStrip(true);
                    var hz = ruleStrip(false);
                    for (int i = 1; i <= 2; i++) {
                        g.drawImage(v, Math.round(i * w / 3f) - 2, 0, 5, h, null);
                        g.drawImage(hz, 0, Math.round(i * h / 3f) - 2, w, 5, null);
                    }
                    v.flush();
                    hz.flush();
                });
    }
}
