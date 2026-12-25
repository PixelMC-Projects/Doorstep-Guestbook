package cn.pixelmc.doorstepguestbook.client.camera;

import java.awt.*;
import java.awt.font.TextAttribute;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Small vector and type primitives shared by the field camera, prints and landmark letters. Every
 * painter operates in logical units on a disposable, transparent AWT plate.
 */
final class CameraPaper {
    static final int CREAM = 0xfffbf3e4,
            BRASS = 0xffd4a034,
            SILVER = 0xffe4d5ba,
            NIGHT = 0xff241610,
            INK = 0xff352417,
            PINE = 0xff2e6b42,
            RED = 0xffa32e32;
    static final Font FACE =
            font("Microsoft YaHei UI", "PingFang SC", "Noto Sans CJK SC", "Dialog");
    static final Font SONG =
            font("STZhongsong", "Songti SC", "Noto Serif CJK SC", "SimSun", "Serif");
    static final Font NUMBER = new Font("Monospaced", Font.PLAIN, 12);
    private static final Font LATIN = new Font("Serif", Font.PLAIN, 12);

    record Colors(
            int paper,
            int edge,
            int ink,
            int dim,
            int line,
            int accent,
            int button,
            int label,
            int danger) {
        static final Colors LIGHT =
                new Colors(
                        0xfff9f1df,
                        0xffe6d4b3,
                        INK,
                        0xff7b654b,
                        0x5c9b825e,
                        0xffa32e32,
                        RED,
                        0xfffbf3e4,
                        0xff942f22);
        static final Colors DARK =
                new Colors(
                        0xff2e1e17,
                        0xff21150f,
                        CREAM,
                        0xffcbbba0,
                        0x66d4a034,
                        BRASS,
                        0xffd4a034,
                        0xff2b1c14,
                        0xffffb5a8);
    }

    static Colors colors(boolean night) {
        return night ? Colors.DARK : Colors.LIGHT;
    }

    private CameraPaper() {}

    private static Font font(String... names) {
        for (String name : names) {
            Font f = new Font(name, Font.PLAIN, 15);
            if (f.canDisplay('旅') && (!f.getFamily().equals("Dialog") || name.equals("Dialog")))
                return f;
        }
        return new Font(Font.DIALOG, Font.PLAIN, 15);
    }

    static Color c(int rgb) {
        return new Color(rgb, true);
    }

    static int tint(int rgb, int a) {
        return rgb & 0xffffff | a << 24;
    }

    static void at(Graphics2D g, double x, double y, double s, Consumer<Graphics2D> fn) {
        Graphics2D q = (Graphics2D) g.create();
        try {
            q.translate(x, y);
            q.scale(s, s);
            fn.accept(q);
        } finally {
            q.dispose();
        }
    }

    static void pen(Graphics2D g, int color, double width) {
        g.setColor(c(color));
        g.setStroke(new BasicStroke((float) width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
    }

    static void rule(Graphics2D g, double x0, double y0, double x1, double y1) {
        g.draw(new Line2D.Double(x0, y0, x1, y1));
    }

    static void ring(Graphics2D g, double x, double y, double r) {
        g.draw(circle(x, y, r));
    }

    static void dot(Graphics2D g, double x, double y, double r) {
        g.fill(circle(x, y, r));
    }

    static Ellipse2D circle(double x, double y, double r) {
        return new Ellipse2D.Double(x - r, y - r, 2 * r, 2 * r);
    }

    static Shape round(double x, double y, double w, double h, double r) {
        return new RoundRectangle2D.Double(x, y, w, h, r * 2, r * 2);
    }

    static void flat(Graphics2D g, int color, Shape s) {
        g.setColor(c(color));
        g.fill(s);
    }

    static void path(Graphics2D g, double... points) {
        g.draw(poly(points));
    }

    static Path2D poly(double... points) {
        var p = new Path2D.Double();
        p.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) p.lineTo(points[i], points[i + 1]);
        return p;
    }

    static void diamond(Graphics2D g, double x, double y, double w, double h) {
        g.fill(poly(x - w, y, x, y - h, x + w, y, x, y + h));
    }

    static void star(Graphics2D g, double x, double y, double r) {
        Path2D p = new Path2D.Double();
        p.moveTo(x, y - r);
        p.quadTo(x, y, x + r * .74, y);
        p.quadTo(x, y, x, y + r);
        p.quadTo(x, y, x - .74 * r, y);
        p.quadTo(x, y, x, y - r);
        g.fill(p);
    }

    static void hairline(Graphics2D g, double l, double r, double y, int color) {
        if (r - l < 18) return;
        pen(g, color, .85);
        double m = (l + r) * .5;
        rule(g, l, y, m - 7, y);
        rule(g, m + 7, y, r, y);
        diamond(g, m, y, 3.5, 2.4);
    }

    static void dotted(Graphics2D g, double x, double y, double length, int color) {
        g.setStroke(
                new BasicStroke(
                        .92f,
                        BasicStroke.CAP_ROUND,
                        BasicStroke.JOIN_ROUND,
                        1,
                        new float[] {2.1f, 4.4f},
                        .3f));
        g.setColor(c(color));
        rule(g, x, y, x + length, y);
    }

    static String fit(Graphics2D g, String str, double max) {
        if (str == null || str.isEmpty() || max <= 0) return "";
        FontMetrics fm = g.getFontMetrics();
        if (fm.getStringBounds(str, g).getWidth() <= max) return str;
        int end = str.length();
        while (end > 0 && fm.getStringBounds(str.substring(0, end) + "…", g).getWidth() > max)
            end = str.offsetByCodePoints(end, -1);
        return end == 0 ? "" : str.substring(0, end) + "…";
    }

    static void text(
            Graphics2D g,
            String str,
            double x,
            double y,
            double size,
            int color,
            double anchor,
            double max) {
        type(g, FACE, Font.PLAIN, str, x, y, size, color, anchor, max, 0);
    }

    static void title(
            Graphics2D g,
            String str,
            double x,
            double y,
            double size,
            int color,
            double anchor,
            double max) {
        type(g, SONG, Font.BOLD, str, x, y, size, color, anchor, max, .045);
    }

    static void mono(
            Graphics2D g,
            String str,
            double x,
            double y,
            double size,
            int color,
            double anchor,
            double max) {
        type(g, NUMBER, Font.PLAIN, str, x, y, size, color, anchor, max, .035);
    }

    static void smallCaps(
            Graphics2D g,
            String str,
            double x,
            double y,
            double size,
            int color,
            double anchor,
            double max) {
        type(g, LATIN, Font.BOLD, str, x, y, size, color, anchor, max, .15);
    }

    private static void type(
            Graphics2D g,
            Font base,
            int style,
            String str,
            double x,
            double y,
            double size,
            int color,
            double anchor,
            double max,
            double tracking) {
        Font font = base.deriveFont(style, (float) size);
        if (tracking > 0) font = font.deriveFont(Map.of(TextAttribute.TRACKING, (float) tracking));
        g.setFont(font);
        str = fit(g, str, max);
        if (str.isEmpty()) return;
        var bounds = font.getStringBounds(str, g.getFontRenderContext());
        g.setColor(c(color));
        float baseline = (float) (y - bounds.getCenterY());
        g.drawString(str, (float) (x - anchor * bounds.getWidth()), baseline);
    }

    static int paragraph(
            Graphics2D g,
            String str,
            double x,
            double y,
            double width,
            double size,
            double spacing,
            int color,
            int lines) {
        if (str == null || str.isEmpty()) return 0;
        g.setFont(FACE.deriveFont((float) size));
        var fm = g.getFontMetrics();
        int row = 0, start = 0;
        for (; row < lines && start < str.length(); row++) {
            int end = start;
            while (end < str.length()) {
                int next = str.offsetByCodePoints(end, 1);
                if (str.charAt(end) == '\n'
                        || (end > start
                                && fm.getStringBounds(str, start, next, g).getWidth() > width))
                    break;
                end = next;
            }
            if (end < str.length() && "。，、；：）】」".indexOf(str.charAt(end)) >= 0 && end - start > 1)
                end = str.offsetByCodePoints(end, -1);
            if (end > start && "（【「".indexOf(str.charAt(end - 1)) >= 0 && end - start > 1) end--;
            String line =
                    row == lines - 1
                            ? str.substring(start).replace('\n', ' ')
                            : str.substring(start, end);
            text(g, line, x, y + row * spacing, size, color, 0, width);
            start = end < str.length() && str.charAt(end) == '\n' ? end + 1 : end;
        }
        return row;
    }

    // Fixed seed, tiny repeating fibre tile. No random work in the frame loop.
    private static final class Grain {
        static final BufferedImage TILE = make();

        private static BufferedImage make() {
            BufferedImage tile = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
            int[] pix = ((DataBufferInt) tile.getRaster().getDataBuffer()).getData();
            java.util.Random rng = new java.util.Random(207);
            for (int i = 0; i < pix.length; i++) {
                int tone = rng.nextInt(24) - 12;
                pix[i] = tint(tone > 0 ? 0xfff4dc : 0x301d0f, Math.abs(tone));
            }
            return tile;
        }
    }

    static void paper(Graphics2D g, Shape shape, int top, int bottom) {
        Rectangle2D b = shape.getBounds2D();
        g.setPaint(
                new GradientPaint(
                        (float) b.getX(),
                        (float) b.getY(),
                        c(top),
                        (float) b.getMaxX(),
                        (float) b.getMaxY(),
                        c(bottom)));
        g.fill(shape);
        g.setPaint(new TexturePaint(Grain.TILE, new Rectangle2D.Double(0, 0, 96, 96)));
        g.fill(shape);
    }

    static void postalEdge(Graphics2D g, double x, double y, double width, boolean dark) {
        for (int i = 0; i < Math.floor((width - 4) / 15); i++) {
            double l = x + 15 * i;
            flat(
                    g,
                    (i & 1) == 0
                            ? (dark ? 0xbbecab83 : 0xa6ab5143)
                            : (dark ? 0xbb82aead : 0xa645766e),
                    poly(l, y + 3, l + 2, y, l + 10, y, l + 8, y + 3));
        }
    }

    static void pin(Graphics2D g, double x, double y, double size, int color) {
        at(
                g,
                x,
                y,
                size / 20,
                q -> {
                    pen(q, color, 1.7);
                    Path2D p = new Path2D.Double();
                    p.moveTo(0, 9);
                    p.curveTo(-3, 6, -7, 2, -7, -2);
                    p.curveTo(-7, -11, 7, -11, 7, -2);
                    p.curveTo(7, 2, 3, 6, 0, 9);
                    q.draw(p);
                    ring(q, 0, -2, 2.35);
                });
    }

    static void lens(Graphics2D g, double x, double y, double size, int color) {
        at(
                g,
                x,
                y,
                size / 24,
                q -> {
                    pen(q, color, 1.7);
                    Path2D body = new Path2D.Double();
                    body.moveTo(-8, 8);
                    body.quadTo(-10, 8, -10, 6);
                    body.lineTo(-10, -4);
                    body.quadTo(-10, -6, -8, -6);
                    body.lineTo(-5, -6);
                    body.lineTo(-3, -9);
                    body.lineTo(3, -9);
                    body.lineTo(5, -6);
                    body.lineTo(8, -6);
                    body.quadTo(10, -6, 10, -4);
                    body.lineTo(10, 6);
                    body.quadTo(10, 8, 8, 8);
                    body.closePath();
                    q.draw(body);
                    ring(q, 0, .5, 4.1);
                    dot(q, 7, -3.2, .9);
                });
    }

    static void aperture(Graphics2D g, double x, double y, double radius, int color) {
        at(
                g,
                x,
                y,
                radius / 13,
                q -> {
                    pen(q, color, 1.3);
                    ring(q, 0, 0, 12);
                    for (int i = 0; i < 6; i++) {
                        rule(q, -4.3, 11, -4.3, -2.48);
                        q.rotate(Math.PI / 3);
                    }
                });
    }

    static void check(Graphics2D g, double x, double y, double size, int color) {
        at(
                g,
                x,
                y,
                size / 18,
                q -> {
                    pen(q, color, 2.1);
                    path(q, -6, 0, -1.8, 4.3, 6.7, -4.3);
                });
    }

    static void rotateBack(Graphics2D g, double x, double y, double size, int color) {
        at(
                g,
                x,
                y,
                size / 20,
                q -> {
                    pen(q, color, 1.65);
                    q.draw(new Arc2D.Double(-7, -7, 14, 14, 156, -293, Arc2D.OPEN));
                    path(q, -7, -8, -7, -2, -1, -2);
                });
    }

    static void escape(Graphics2D g, double x, double y, double size, int color) {
        at(
                g,
                x,
                y,
                size / 20,
                q -> {
                    pen(q, color, 1.65);
                    path(q, -2, -6, -8, 0, -2, 6);
                    rule(q, -8, 0, 8, 0);
                });
    }

    static void key(
            Graphics2D g, String str, double x, double y, double w, boolean active, int color) {
        Shape s = round(x - w * .5, y - 10.5, w, 21, 4);
        flat(g, active ? color : tint(color, 17), s);
        pen(g, tint(color, active ? 244 : 130), .9);
        g.draw(s);
        mono(g, str, x, y, 12.5, active ? NIGHT : color, .5, w - 3);
    }

    static void pine(Graphics2D g, double x, double y, double height, int ink) {
        at(
                g,
                x,
                y,
                height / 30,
                q -> {
                    Path2D p =
                            poly(
                                    0, -30, -4.3, -21, -1.7, -22, -7, -14, -3.6, -15, -9, -6, -5,
                                    -8, -11, -1, -.8, -3, -.8, 0, .8, 0, .8, -3, 11, -1, 5, -8, 9,
                                    -6, 3.6, -15, 7, -14, 1.7, -22, 4.3, -21);
                    p.closePath();
                    flat(q, ink, p);
                });
    }

    /** Engraved mountain and spruce silhouette used only on the trim, outside the sensor. */
    static void ridge(Graphics2D g, double x, double y, double width, int ink) {
        at(
                g,
                x,
                y,
                width / 210,
                q -> {
                    pen(q, tint(ink, 116), .95);
                    path(
                            q, 0, 0, 19, -5, 35, -14, 39, -13, 50, -24, 56, -21, 62, -27, 74, -19,
                            81, -22, 99, -9, 115, -14, 133, -8, 155, -14, 179, -5, 210, 0);
                    path(
                            q, 21, -4, 39, -13, 44, -13, 51, -20, 55, -17, 62, -27, 59, -18, 55,
                            -13, 66, -19, 78, -15, 96, -5);
                    path(q, 144, -10, 154, -18, 173, -10, 183, -9, 189, -4);
                    for (int j = 0; j < 9; j++)
                        rule(q, 69 + j * 2, -20 + .77 * j, 72 + j * 2, -17 + .77 * j);
                    pen(q, tint(ink, 180), .85);
                    for (int j = 0; j < 3; j++)
                        rule(q, 24 + 11 * j, -1 + 2 * j, 179 - 16 * j, -1 + 2 * j);
                    for (int i = 0; i < 7; i++)
                        pine(
                                q,
                                108 + 8 * i,
                                -1,
                                new int[] {7, 10, 18, 11, 13, 8, 6}[i],
                                tint(ink, 172));
                    ring(q, 93, -24, 6);
                    star(q, 44, -29, 3.2);
                    star(q, 151, -28, 3);
                });
    }

    static final List<String> STAMPS = List.of("snow", "cherry", "coast", "wheat", "moss", "star");
    private static final int[] SKY = {
        0xff23485d, 0xffac485c, 0xff246785, 0xffad6335, 0xff284f43, 0xff383958
    };
    private static final int[] GLOW = {
        0xff98babb, 0xffffc9ab, 0xff79c2c2, 0xffffc172, 0xff95b37c, 0xff9b83aa
    };

    /** Six small perforated illustrations. Can be painted without the companion Hub installed. */
    static void stamp(Graphics2D g, String id, double x, double y, double size, double angle) {
        int idx = Math.max(0, STAMPS.indexOf(id));
        at(
                g,
                x,
                y,
                size / 60,
                q -> {
                    q.rotate(angle);
                    flat(q, 0x35201218, round(-28, -28, 59, 62, 1));
                    Shape edge = round(-29, -30, 58, 60, .5);
                    flat(q, 0xfffff4d8, edge);
                    pen(q, 0xfff7ebcd, 3.2);
                    q.setStroke(
                            new BasicStroke(
                                    3.6f,
                                    BasicStroke.CAP_ROUND,
                                    BasicStroke.JOIN_BEVEL,
                                    1,
                                    new float[] {.3f, 5},
                                    0));
                    q.draw(edge);
                    Shape art = round(-25, -26, 50, 52, .4);
                    q.clip(art);
                    q.setPaint(new GradientPaint(0, -26, c(SKY[idx]), 0, 15, c(GLOW[idx])));
                    q.fill(art);
                    q.setColor(c(CREAM));
                    dot(q, 10, -12, idx == 3 ? 8 : 5);
                    star(q, -9, -16, 2.5);
                    dot(q, 17, 0, 1);
                    flat(
                            q,
                            tint(SKY[idx], 152),
                            poly(
                                    -25, 4, -19, 2, -9, -7, 3, 3, 9, 0, 18, 4, 25, 0, 25, 26, -25,
                                    26));
                    int shadow = 0xff1a3640;
                    if (idx == 1) {
                        flat(
                                q,
                                0xff725040,
                                poly(-18, 24, -12, -2, -7, -9, -10, 6, -2, -3, -10, 13, -12, 24));
                        for (int i = 0; i < 9; i++) {
                            q.setColor(c(i % 2 == 0 ? 0xffed8f96 : 0xffffd3ad));
                            dot(
                                    q,
                                    -10 + 11 * Math.cos(i * 1.83),
                                    -6 + 6 * Math.sin(i * 1.83),
                                    7 - i % 3);
                        }
                        flat(q, shadow, poly(-26, 18, -12, 10, 0, 9, 26, 14, 26, 26, -26, 26));
                        pen(q, 0xffffc396, 1.4);
                        q.draw(new Arc2D.Double(-5, 8, 29, 11, 5, 170, Arc2D.OPEN));
                    } else if (idx == 2) {
                        flat(q, shadow, poly(-26, 11, 26, 6, 26, 26, -26, 26));
                        flat(q, CREAM, poly(-14, 12, -10, -9, -5, -9, -2, 12));
                        flat(q, 0xffb54533, poly(-13, -10, -7, -15, 0, -10));
                        flat(q, 0xffca413c, poly(-12, 3, -11, -2, -4, -2, -3, 3));
                        pen(q, BRASS, 1.1);
                        for (int i = 0; i < 4; i++)
                            rule(q, -4 + i * 3, 14 + i * 2, 18 - i, 14 + i * 2);
                    } else if (idx == 3) {
                        flat(q, 0xff94522e, poly(-26, 9, 1, 0, 25, 4, 25, 26, -26, 26));
                        pen(q, 0xffffe0a3, 1.4);
                        for (int i = -1; i <= 1; i++) {
                            at(
                                    q,
                                    i * 11,
                                    23,
                                    i == 0 ? 1 : .7,
                                    t -> {
                                        t.rotate(.08);
                                        rule(t, 0, 0, 0, -28);
                                        for (int j = 0; j < 5; j++) {
                                            rule(t, 0, -8 - j * 4, -4, -13 - j * 4);
                                            rule(t, 0, -8 - j * 4, 4, -13 - j * 4);
                                        }
                                    });
                        }
                    } else if (idx == 5) {
                        flat(q, shadow, poly(-26, 11, -7, 12, 6, 5, 25, 9, 25, 27, -26, 27));
                        q.setColor(c(CREAM));
                        star(q, -6, -10, 9);
                        star(q, 16, 3, 3);
                        pen(q, 0xc8ffedbf, .8);
                        q.draw(new Arc2D.Double(-35, -15, 66, 21, 190, 162, Arc2D.OPEN));
                        pine(q, -13, 19, 15, shadow);
                    } else {
                        flat(
                                q,
                                idx == 0 ? 0xffd4e4dd : shadow,
                                poly(-27, 8, 1, 12, 28, 5, 28, 28, -28, 28));
                        pine(q, -16, 17, 28, shadow);
                        pine(q, -22, 20, 16, SKY[idx]);
                        pine(q, 18, 15, 16, shadow);
                        if (idx == 0) {
                            flat(q, 0xff924431, poly(-7, 14, -7, 4, 2, -4, 12, 4, 12, 14));
                            pen(q, CREAM, 3.4);
                            path(q, -10, 4, 2, -6, 14, 4);
                            flat(q, 0xffffcc69, round(-2, 5, 6, 6, 0));
                            pen(q, 0xff924431, .9);
                            rule(q, 1, 5, 1, 11);
                        } else {
                            pine(q, 2, 23, 35, shadow);
                            pine(q, 11, 17, 19, shadow);
                            q.setColor(c(0xffffdf7d));
                            for (int i = 1; i <= 13; i++)
                                dot(q, Math.sin(i * 9) * 19, Math.cos(i * 4) * 10 + 6, 1.16);
                        }
                    }
                });
    }

    static void postmark(Graphics2D g, double x, double y, double radius, int color) {
        at(
                g,
                x,
                y,
                radius / 22,
                q -> {
                    q.rotate(-.19);
                    pen(q, color, 1);
                    ring(q, 0, 0, 21);
                    ring(q, 0, 0, 18.6);
                    for (int j = -1; j <= 1; j++) {
                        Path2D wave = new Path2D.Double();
                        double a = j * 5;
                        wave.moveTo(-65, a);
                        wave.curveTo(-53, a - 6, -46, a + 5, -34, a);
                        wave.quadTo(-27, a - 3, -21, a);
                        q.draw(wave);
                    }
                    for (int i = 0; i < 6; i++) {
                        rule(q, 0, 3, 0, 12);
                        path(q, -3, 8, 0, 6, 3, 8);
                        q.rotate(Math.PI / 3);
                    }
                    ring(q, 0, 0, 2);
                });
    }
}
