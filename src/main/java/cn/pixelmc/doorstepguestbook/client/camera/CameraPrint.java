package cn.pixelmc.doorstepguestbook.client.camera;

import static cn.pixelmc.doorstepguestbook.client.camera.CameraPaper.*;
import static cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraArt.layer;

import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Box;
import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraGeometry.Proof;
import cn.pixelmc.doorstepguestbook.client.guide.LandmarkGuideState;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;

/** A clean print and a detachable right-hand receipt. The photograph is a separate texture. */
final class CameraPrint {
    private CameraPrint() {}

    static BufferedImage shade(boolean dark) {
        return layer(
                144,
                96,
                g -> {
                    g.setPaint(
                            new RadialGradientPaint(
                                    72,
                                    38,
                                    86,
                                    new float[] {0, .65f, 1},
                                    new Color[] {
                                        c(dark ? 0x87172535 : 0x71453c2c),
                                        c(dark ? 0xbd131f2c : 0xa3272d2d),
                                        c(dark ? 0xe40d1521 : 0xcc17252d)
                                    }));
                    g.fillRect(0, 0, 144, 96);
                });
    }

    static Box paperBox(Proof p) {
        Box card = p.card();
        int r = (int) Math.ceil(15 * p.scale());
        return new Box(card.x() - r, card.y() - r, card.width() + 2 * r, card.height() + 2 * r);
    }

    static BufferedImage preview(
            Proof p, String name, boolean dark, boolean hover, boolean active) {
        return layer(
                p.w(),
                p.h(),
                g -> {
                    draw(g, shade(dark), new Box(0, 0, p.w(), p.h()));
                    draw(g, paper(p, name, dark), paperBox(p));
                    draw(g, help(p, dark, hover, active), LandmarkCameraGeometry.helpButton(p));
                });
    }

    private static void draw(Graphics2D g, BufferedImage art, Box b) {
        g.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(art, b.x(), b.y(), b.width(), b.height(), null);
        art.flush();
    }

    static BufferedImage paper(Proof p, String name, boolean dark) {
        return paper(p, name, dark, "snow");
    }

    static BufferedImage paper(Proof p, String name, boolean dark, String postage) {
        Box b = paperBox(p);
        return layer(
                b.width(),
                b.height(),
                g -> {
                    g.translate(-b.x(), -b.y());
                    double s = p.scale();
                    Box card = p.card(), photo = p.photo(), foot = p.footer();
                    double y = (photo.y() - card.y()) / s;
                    double x = (photo.x() - card.x()) / s;
                    double pw = photo.width() / s, ph = photo.height() / s;
                    double w = card.width() / s, h = card.height() / s;
                    Colors tone = colors(dark);
                    at(
                            g,
                            card.x(),
                            card.y(),
                            s,
                            q -> {
                                double tear = p.split() ? x + pw + 20 : w;
                                Shape outline = round(0, 0, w, h, 7);
                                // Only stroke the outside for the contact shadow. The print area is
                                // never
                                // overdrawn in a stack of translucent rectangles.
                                for (int i = 4; i > 0; i--) {
                                    pen(q, 0x19050913, i * 5.6);
                                    q.draw(round(.5, 3, w - 1, h - 2, 7));
                                }
                                Shape old = q.getClip();
                                q.clip(outline);
                                if (p.split()) {
                                    CameraPaper.paper(
                                            q,
                                            round(tear, 0, w - tear, h, 0),
                                            tone.paper(),
                                            tone.edge());
                                    // The photo is an actual opaque texture on top. Texture just
                                    // the margins.
                                    Area mat = new Area(new Rectangle2D.Double(0, 0, tear, h));
                                    mat.subtract(
                                            new Area(
                                                    new Rectangle2D.Double(
                                                            x + 1, y + 1, pw - 2, ph - 2)));
                                    CameraPaper.paper(q, mat, 0xfffff8e7, 0xffe9d9b8);
                                    pen(q, 0xb86c4e31, .85);
                                    rule(q, tear, 0, tear, h);
                                    pen(q, dark ? 0x61efca87 : 0x9b896c4d, 1.25);
                                    q.setStroke(
                                            new BasicStroke(
                                                    .95f,
                                                    BasicStroke.CAP_ROUND,
                                                    BasicStroke.JOIN_ROUND,
                                                    1,
                                                    new float[] {2.3f, 5f},
                                                    0));
                                    rule(q, tear + 6, 0, tear + 6, h);
                                    for (double yc : new double[] {0, h}) {
                                        flat(q, 0xff1c2732, circle(tear, yc, 8.4));
                                        pen(q, 0x82876235, 1);
                                        ring(q, tear, yc, 8.6);
                                    }
                                    // The caption sits on the physical mat rather than on the
                                    // player's image.
                                    double cy = y + ph + 25;
                                    pin(q, x + 10, cy, 19, RED);
                                    title(
                                            q,
                                            LandmarkCameraArt.desk(name),
                                            x + 29,
                                            cy,
                                            19,
                                            INK,
                                            0,
                                            pw - 246);
                                    mono(q, "8:5", x + pw - 132, cy, 13.7, 0xff6a543a, 1, 55);
                                    pen(q, 0xffa88958, 1);
                                    diamond(q, x + pw - 116, cy, 2.6, 2.6);
                                    mono(q, "1280 × 800", x + pw - 2, cy, 14, 0xff5c594a, 1, 108);
                                    postalEdge(q, x, h - 14, pw, false);
                                } else {
                                    Area mat = new Area(outline);
                                    mat.subtract(
                                            new Area(
                                                    new Rectangle2D.Double(
                                                            x + 1, y + 1, pw - 2, ph - 2)));
                                    CameraPaper.paper(q, mat, tone.paper(), tone.edge());
                                    double cy = y + ph + 21;
                                    pin(q, x + 10, cy, 17, tone.accent());
                                    title(
                                            q,
                                            LandmarkCameraArt.desk(name),
                                            x + 28,
                                            cy,
                                            16.7,
                                            tone.ink(),
                                            0,
                                            pw - 212);
                                    mono(
                                            q,
                                            "8:5  /  1280 × 800",
                                            x + pw,
                                            cy,
                                            13.3,
                                            tone.dim(),
                                            1,
                                            182);
                                    postalEdge(q, x, cy + 17, pw, dark);
                                }
                                q.setClip(old);
                                pen(q, tone.line(), 1.1);
                                q.draw(outline);
                                // Recessed lip around the exact 8:5 sensor. All corner tabs stay
                                // off-image.
                                pen(q, 0xb56f5736, 1);
                                q.draw(round(x - 1, y - 1, pw + 2, ph + 2, .3));
                                for (int a : new int[] {1, -1})
                                    for (int v : new int[] {1, -1}) {
                                        at(
                                                q,
                                                a > 0 ? x : x + pw,
                                                v > 0 ? y : y + ph,
                                                1,
                                                k -> {
                                                    k.scale(a, v);
                                                    pen(
                                                            k,
                                                            p.split() ? 0xffad8e5c : tone.accent(),
                                                            1.4);
                                                    path(k, -6, 14, -6, -6, 14, -6);
                                                    diamond(k, -6, -6, 2, 2);
                                                });
                                    }
                            });
                    at(
                            g,
                            p.split() ? foot.x() : photo.x(),
                            card.y(),
                            s,
                            q -> {
                                double wide = foot.width() / s;
                                double cy = p.split() ? 42 : 29;
                                lens(q, 14, cy, 25, tone.accent());
                                title(q, "照片确认", 37, cy, 22, tone.ink(), 0, 145);
                                if (p.split()) {
                                    hairline(q, 0, wide, 72, tone.line());
                                    // Original winter postage engraving. Occupies the area replaced
                                    // by
                                    // manual help; the invitation never intrudes on the clean
                                    // print.
                                    at(
                                            q,
                                            wide * .5,
                                            130,
                                            1,
                                            l -> {
                                                ridge(l, -wide * .5, 26, wide * .67, tone.accent());
                                                stamp(l, postage, wide * .5 - 39, -1, 74, .12);
                                                postmark(
                                                        l,
                                                        wide * .5 - 84,
                                                        11,
                                                        23,
                                                        dark ? 0xc4f3c48b : 0xaa91452b);
                                                pen(l, tone.accent(), .86);
                                                star(l, -56, -23, 5);
                                                star(l, -69, -12, 2.7);
                                                star(l, 16, -29, 3.8);
                                            });
                                    double dy = (foot.y() - card.y()) / s - 51;
                                    pen(q, tone.line(), .9);
                                    rule(q, 0, dy, wide * .5 - 32, dy);
                                    rule(q, wide * .5 + 32, dy, wide, dy);
                                    aperture(q, wide * .5, dy, 12, tone.accent());
                                    diamond(q, wide * .5 - 22, dy, 2, 2);
                                    diamond(q, wide * .5 + 22, dy, 2, 2);
                                } else {
                                    hairline(q, 181, wide - 62, cy, tone.line());
                                    double dy = (foot.y() - card.y()) / s - 40;
                                    ridge(q, wide * .5 - 85, dy + 9, 170, tone.accent());
                                }
                            });
                });
    }

    static BufferedImage help(Proof p, boolean dark, boolean hot, boolean active) {
        Box b = LandmarkCameraGeometry.helpButton(p);
        Colors t = colors(dark);
        int a = active ? t.label() : hot ? t.accent() : t.dim();
        return layer(
                b.width(),
                b.height(),
                g ->
                        at(
                                g,
                                b.width() * .5,
                                b.height() * .5,
                                p.scale(),
                                q -> {
                                    if (active || hot)
                                        flat(
                                                q,
                                                active ? t.button() : tint(t.accent(), 30),
                                                circle(0, 0, 13.5));
                                    pen(q, a, hot ? 1.5 : 1.1);
                                    ring(q, 0, 0, 12.5);
                                    text(q, "?", 0, -.25, 16.5, a, .5, 18);
                                }));
    }

    static BufferedImage guide(Proof p, boolean dark, boolean invitation, int hover) {
        var layout = LandmarkCameraGeometry.reviewGuide(p, invitation);
        Box b = layout.card();
        Colors t = colors(dark);
        double s = p.scale(), w = b.width() / s, h = b.height() / s;
        return layer(
                b.width(),
                b.height(),
                g -> {
                    at(
                            g,
                            0,
                            0,
                            s,
                            q -> {
                                Shape tile = round(1, 1, w - 2, h - 2, 4);
                                flat(q, t.paper(), round(0, 0, w, h, 0));
                                flat(q, tint(t.accent(), dark ? 14 : 17), tile);
                                pen(q, t.line(), .9);
                                q.draw(tile);
                                flat(q, t.accent(), round(1, 12, 2.4, h - 24, .7));
                                if (invitation) {
                                    double cy = p.split() ? 21 : h * .5;
                                    text(q, "首次拍照确认？", 14, cy, 14.5, t.ink(), 0, 134);
                                    if (!p.split())
                                        text(
                                                q,
                                                LandmarkGuideState.cameraReviewHelpTitle(),
                                                134,
                                                cy,
                                                13.5,
                                                t.dim(),
                                                0,
                                                176);
                                } else {
                                    title(
                                            q,
                                            LandmarkGuideState.cameraReviewHelpTitle(),
                                            15,
                                            21,
                                            16.5,
                                            t.ink(),
                                            0,
                                            w - 59);
                                    paragraph(
                                            q,
                                            LandmarkGuideState.cameraReviewHelpBody(),
                                            15,
                                            48,
                                            w - 30,
                                            13.2,
                                            19.6,
                                            t.dim(),
                                            p.split() ? 6 : 2);
                                }
                            });
                    g.translate(-b.x(), -b.y());
                    action(
                            g,
                            layout.primaryBtn(),
                            invitation ? "查看" : "知道了",
                            hover == 0,
                            true,
                            t,
                            s);
                    action(g, layout.skipBtn(), "跳过", hover == 1, false, t, s);
                    var close = layout.closeBtn();
                    at(
                            g,
                            close.x() + close.width() * .5,
                            close.y() + close.height() * .5,
                            s,
                            q -> {
                                if (hover == 2) flat(q, tint(t.accent(), 35), circle(0, 0, 12));
                                pen(q, hover == 2 ? t.accent() : t.dim(), 1.55);
                                rule(q, -4, -4, 4, 4);
                                rule(q, -4, 4, 4, -4);
                            });
                });
    }

    private static void action(
            Graphics2D g,
            Box b,
            String str,
            boolean hover,
            boolean primary,
            Colors t,
            double scale) {
        at(
                g,
                b.x(),
                b.y(),
                scale,
                q -> {
                    double w = b.width() / scale, h = b.height() / scale;
                    Shape tile = round(1, 1, w - 2, h - 2, 4);
                    if (primary || hover)
                        flat(q, primary ? t.button() : tint(t.accent(), 32), tile);
                    if (primary && hover) {
                        pen(q, t.label(), 1);
                        q.draw(round(3.5, 3.5, w - 7, h - 7, 2));
                    }
                    text(q, str, w * .5, h * .5, 13.1, primary ? t.label() : t.ink(), .5, w - 6);
                });
    }

    static BufferedImage controls(
            Proof p,
            boolean dark,
            String status,
            boolean error,
            boolean busy,
            boolean invalid,
            int hover,
            float progress) {
        Colors t = colors(dark);
        Box b = p.footer();
        double s = p.scale(), w = b.width() / s;
        return layer(
                b.width(),
                b.height(),
                g -> {
                    int color = error ? t.danger() : busy ? t.accent() : t.dim();
                    at(
                            g,
                            0,
                            0,
                            s,
                            q -> {
                                if (p.split()) hairline(q, 0, w, 1, t.line());
                                double cy = p.split() ? 24 : 13;
                                if (error) {
                                    pen(q, color, 1.4);
                                    ring(q, 10, cy, 8);
                                    rule(q, 10, cy - 4, 10, cy + 1);
                                    dot(q, 10, cy + 4, .9);
                                } else if (busy) aperture(q, 10, cy, 8.4, color);
                                else pin(q, 10, cy, 18, t.accent());
                                paragraph(
                                        q,
                                        status,
                                        28,
                                        cy,
                                        w - 29,
                                        p.split() ? 14.4 : 13.4,
                                        p.split() ? 21 : 18,
                                        color,
                                        p.split() ? 4 : 2);
                                if (busy && progress >= 0) {
                                    double py = p.split() ? 96 : 41;
                                    flat(q, tint(color, 42), round(0, py, w, 3, 1.5));
                                    flat(
                                            q,
                                            t.accent(),
                                            round(0, py, w * Math.min(1, progress), 3, 1.5));
                                }
                            });
                    g.translate(-b.x(), -b.y());
                    Box[] zones = {p.discard(), p.retake(), p.confirm()};
                    for (int i = 0; i < zones.length; i++) {
                        int id = i;
                        var zone = zones[i];
                        at(
                                g,
                                zone.x(),
                                zone.y(),
                                s,
                                q -> {
                                    double width = zone.width() / s, h = zone.height() / s;
                                    boolean disabled = (busy || invalid) && id != 0;
                                    boolean hot = hover == id && !disabled;
                                    boolean primary = invalid ? id == 0 : id == 2;
                                    int fg = primary ? t.label() : id == 0 ? t.dim() : t.ink();
                                    if (disabled)
                                        q.setComposite(AlphaComposite.SrcOver.derive(.38f));
                                    Shape button = round(1, 1, width - 2, h - 2, 5);
                                    if (primary) {
                                        q.setPaint(
                                                new GradientPaint(
                                                        0,
                                                        0,
                                                        c(
                                                                hot
                                                                        ? (dark
                                                                                ? 0xffffe6b6
                                                                                : 0xff397762)
                                                                        : t.button()),
                                                        0,
                                                        (float) h,
                                                        c(dark ? 0xffe1b973 : 0xff204e41)));
                                        q.fill(button);
                                        pen(q, tint(fg, hot ? 161 : 72), 1);
                                        q.draw(round(4, 4, width - 8, h - 8, 3));
                                    } else if (id != 0 || hot) {
                                        flat(q, tint(t.accent(), hot ? 32 : 10), button);
                                        pen(q, hot ? t.accent() : t.line(), hot ? 1.6 : 1);
                                        q.draw(button);
                                    }
                                    if (hot) {
                                        pen(q, t.accent(), 1.6);
                                        q.draw(round(1, 1, width - 2, h - 2, 5));
                                    }
                                    String label =
                                            id == 2
                                                    ? (invalid ? "凭据失效" : busy ? "处理中…" : "确认使用")
                                                    : id == 1
                                                            ? "原地重拍"
                                                            : invalid ? "返回" : busy ? "退出" : "放弃";
                                    double cy = h * .5;
                                    if (id == 0) escape(q, 18, cy, 17, fg);
                                    else if (id == 1) rotateBack(q, 20, cy, 19, fg);
                                    else if (disabled) aperture(q, 20, cy, 9, fg);
                                    else check(q, 20, cy, 19, fg);
                                    String shortcut = id == 0 ? "Esc" : id == 1 ? "R" : "Enter";
                                    double kw = id == 0 ? 34 : id == 1 ? 24 : 49;
                                    double off = id == 0 ? 33 : 39;
                                    text(
                                            q,
                                            label,
                                            off,
                                            cy,
                                            primary ? 16 : 15,
                                            fg,
                                            0,
                                            width - off - kw - 18);
                                    if (!disabled)
                                        key(q, shortcut, width - kw * .5 - 12, cy, kw, false, fg);
                                });
                    }
                });
    }
}
