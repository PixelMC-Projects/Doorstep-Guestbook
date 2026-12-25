package cn.pixelmc.doorstepguestbook.client.camera;

/**
 * Pure geometry and Winter Station visual palette for the 8:5 landmark viewfinder HUD and review
 * frame. Shared by in-game rendering and isolated offscreen visual verification.
 */
public final class LandmarkCameraGeometry {
    public static final long SHUTTER_FLASH_NS = 210_000_000L;

    public record Frame(
            int viewportW,
            int viewportH,
            int x,
            int y,
            int width,
            int height,
            int bracketArm,
            int inset) {
        public int right() {
            return x + width;
        }

        public int bottom() {
            return y + height;
        }

        public int centerX() {
            return x + width / 2;
        }

        public int centerY() {
            return y + height / 2;
        }
    }

    private LandmarkCameraGeometry() {}

    /** Dimensions are physical render target pixels. GUI scale must never alter saved content. */
    public static Frame computeViewfinder(int viewportW, int viewportH) {
        if (viewportW < 8 || viewportH < 5)
            throw new IllegalArgumentException("Framebuffer too small");
        float s = scale(viewportW, viewportH);
        int top = Math.round(49 * s), bottom = Math.round(63 * s);
        int unit =
                Math.max(
                        1,
                        Math.min(
                                (viewportW - Math.round(36 * s)) / 8,
                                (viewportH - top - bottom) / 5));
        int w = unit * 8, h = unit * 5;
        return new Frame(
                viewportW,
                viewportH,
                (viewportW - w) / 2,
                Math.max(0, Math.min(viewportH - h, (viewportH - h + top - bottom) / 2)),
                w,
                h,
                Math.max(8, Math.round(27 * s)),
                Math.max(4, Math.round(12 * s)));
    }

    public static float scale(int w, int h) {
        float space = Math.min(w / 620f, h / 520f);
        return Math.min(space, Math.max(.83f, Math.min(w / 1200f, h / 780f)));
    }

    public record Box(int x, int y, int width, int height) {
        public int right() {
            return x + width;
        }

        public int bottom() {
            return y + height;
        }

        public boolean contains(double mx, double my) {
            return mx >= x && mx < right() && my >= y && my < bottom();
        }
    }

    /** Disjoint top, bottom and side bands around a transparent opening. */
    static Box[] outside(Box b, Box hole) {
        if (hole.x() < b.x()
                || hole.y() < b.y()
                || hole.right() > b.right()
                || hole.bottom() > b.bottom()
                || hole.width() < 1
                || hole.height() < 1) return new Box[] {b};
        return new Box[] {
            new Box(b.x(), b.y(), b.width(), hole.y() - b.y()),
            new Box(b.x(), hole.bottom(), b.width(), b.bottom() - hole.bottom()),
            new Box(b.x(), hole.y(), hole.x() - b.x(), hole.height()),
            new Box(hole.right(), hole.y(), b.right() - hole.right(), hole.height())
        };
    }

    static Box[] sensorTrim(Frame f) {
        int s = Math.max(1, Math.round(42 * scale(f.viewportW(), f.viewportH())));
        Box b = new Box(0, 0, f.viewportW(), f.viewportH());
        if (f.width() < 4 * s || f.height() < 4 * s) return new Box[] {b};
        var strips =
                java.util.Arrays.copyOf(
                        outside(
                                b,
                                new Box(
                                        f.x() + s,
                                        f.y() + s,
                                        f.width() - s * 2,
                                        f.height() - s * 2)),
                        5);
        strips[4] = new Box(f.centerX() - s / 2, f.centerY() - s / 2, s, s);
        return strips;
    }

    public record Proof(
            int w,
            int h,
            float scale,
            Box card,
            Box photo,
            Box footer,
            Box discard,
            Box retake,
            Box confirm) {
        public boolean split() {
            return footer.x() >= photo.right();
        }

        public int pick(double x, double y) {
            return discard.contains(x, y)
                    ? 0
                    : retake.contains(x, y) ? 1 : confirm.contains(x, y) ? 2 : -1;
        }
    }

    /**
     * Landscape keeps the photograph unobstructed alongside its receipt. On narrow displays the
     * same controls move below the photo. Only the display box changes, never its crop.
     */
    public static Proof proof(int w, int h) {
        boolean split = w >= h * 1.32;
        float s = split ? Math.min(w / 1200f, h / 650f) : Math.min(w / 664f, h / 712f);
        int unit = Math.max(1, (int) Math.floor((split ? 100 : 75) * s));
        int pw = unit * 8, ph = unit * 5;
        int pad = Math.round((split ? 20 : 17) * s);
        int cw = pw + 2 * pad + (split ? Math.round(318 * s) : 0);
        int ch = ph + Math.round((split ? 82 : 307) * s);
        Box card = new Box((w - cw) / 2, (h - ch) / 2, cw, ch);
        Box photo = new Box(card.x() + pad, card.y() + (split ? pad : Math.round(58 * s)), pw, ph);
        Box footer, discard, retake, confirm;
        if (split) {
            int left = photo.right() + Math.round(47 * s);
            int right = card.right() - Math.round(27 * s);
            int bw = right - left;
            footer = new Box(left, card.bottom() - Math.round(288 * s), bw, Math.round(288 * s));
            confirm = new Box(left, card.bottom() - Math.round(176 * s), bw, Math.round(48 * s));
            retake = new Box(left, card.bottom() - Math.round(116 * s), bw, Math.round(45 * s));
            discard = new Box(left, card.bottom() - Math.round(62 * s), bw, Math.round(41 * s));
        } else {
            int bh = Math.round(43 * s), by = card.bottom() - Math.round(59 * s);
            int gap = Math.round(12 * s),
                    primary = Math.round(175 * s),
                    secondary = Math.round(162 * s);
            footer =
                    new Box(
                            photo.x(),
                            card.bottom() - Math.round(109 * s),
                            pw,
                            Math.round(109 * s));
            discard = new Box(photo.x(), by, Math.round(117 * s), bh);
            retake = new Box(photo.right() - primary - gap - secondary, by, secondary, bh);
            confirm = new Box(photo.right() - primary, by, primary, bh);
        }
        return new Proof(w, h, s, card, photo, footer, discard, retake, confirm);
    }

    public record ReviewGuideLayout(
            Box helpButton, Box card, Box primaryBtn, Box skipBtn, Box closeBtn) {
        /** Returns 0 = primary, 1 = skip, 2 = close, -1 = none. */
        public int pickButton(double x, double y) {
            if (closeBtn.contains(x, y)) return 2;
            if (primaryBtn.contains(x, y)) return 0;
            if (skipBtn.contains(x, y)) return 1;
            return -1;
        }
    }

    public static Box helpButton(Proof p) {
        int d = Math.max(1, Math.round(p.scale() * 36));
        return new Box(
                (p.split() ? p.footer().right() : p.photo().right()) - d,
                p.card().y() + Math.round((p.split() ? 24 : 11) * p.scale()),
                d,
                d);
    }

    /** The invitation and help share the illustration area. Neither hides any photo pixels. */
    public static ReviewGuideLayout reviewGuide(Proof p, boolean inviteOnly) {
        float s = p.scale();
        Box f = p.footer();
        int h = Math.round((p.split() ? (inviteOnly ? 83 : 209) : (inviteOnly ? 54 : 126)) * s);
        int y = f.y() - h - Math.round((p.split() ? 8 : 5) * s);
        Box card = new Box(f.x(), y, f.width(), h);
        int d = Math.round((p.split() ? 26 : 29) * s);
        int margin = Math.round(9 * s);
        Box close = new Box(card.right() - d - margin, y + Math.round(7 * s), d, d);
        int bw = Math.round((p.split() ? 84 : 78) * s),
                sw = Math.round(58 * s),
                bh = Math.round(31 * s);
        int end = card.right() - margin;
        int by = card.bottom() - margin - bh;
        if (!p.split() && inviteOnly) {
            by = y + (h - bh) / 2;
            end = close.x() - margin;
        }
        return new ReviewGuideLayout(
                helpButton(p),
                card,
                new Box(end - bw, by, bw, bh),
                new Box(end - bw - sw - margin, by, sw, bh),
                close);
    }

    /**
     * Native Guestbook hardcover-book geometry shared by {@code GuestbookScreen} (Landmark tab) and
     * {@code LandmarkPhotoReviewScreen}. Uses the exact same 368x228 logical book envelope and
     * adaptive {@code uiScale} as the native "留言" spread so switching tabs or entering photo review
     * never jumps in size or style across 1080p, 1440p, 4K, and GUI Scales 1x-6x.
     */
    public static final int NATIVE_BOOK_W = 368;

    public static final int NATIVE_BOOK_H = 228;
    public static final int NATIVE_ENVELOPE_W = 392;
    public static final int NATIVE_ENVELOPE_H = 268;

    public record NativeBookFrame(
            int guiWidth, int guiHeight, int bookLeft, int bookTop, float uiScale) {
        public double toLocalX(double screenX) {
            float cx = guiWidth * 0.5f;
            return (screenX - cx) / Math.max(0.25f, uiScale) + cx;
        }

        public double toLocalY(double screenY) {
            float cy = guiHeight * 0.5f;
            return (screenY - cy) / Math.max(0.25f, uiScale) + cy;
        }

        public double toScreenX(double localX) {
            float cx = guiWidth * 0.5f;
            return (localX - cx) * uiScale + cx;
        }

        public double toScreenY(double localY) {
            float cy = guiHeight * 0.5f;
            return (localY - cy) * uiScale + cy;
        }
    }

    public static NativeBookFrame nativeBookFrame(int guiWidth, int guiHeight) {
        int gw = Math.max(1, guiWidth);
        int gh = Math.max(1, guiHeight);
        float scale = 1.0f;
        if (gw < NATIVE_ENVELOPE_W || gh < NATIVE_ENVELOPE_H) {
            float sx = (gw - 8.0f) / NATIVE_ENVELOPE_W;
            float sy = (gh - 8.0f) / NATIVE_ENVELOPE_H;
            scale = Math.max(0.50f, Math.min(1.0f, Math.min(sx, sy)));
        }
        int left = (gw - NATIVE_BOOK_W) / 2;
        int top = (gh - NATIVE_BOOK_H) / 2 + 2;
        return new NativeBookFrame(gw, gh, left, top, scale);
    }

    public record NativeReviewLayout(
            NativeBookFrame frame,
            Box book,
            Box photoMat,
            Box photo,
            Box caption,
            Box helpBtn,
            Box closeBtn,
            Box guideCard,
            Box guidePrimary,
            Box guideSkip,
            Box guideClose,
            Box confirmBtn,
            Box retakeBtn,
            Box discardBtn) {
        /** Returns 0 = discard, 1 = retake, 2 = confirm, -1 = none (local book coords). */
        public int pickAction(double lx, double ly) {
            if (discardBtn.contains(lx, ly)) return 0;
            if (retakeBtn.contains(lx, ly)) return 1;
            if (confirmBtn.contains(lx, ly)) return 2;
            return -1;
        }

        /** Returns 0 = primary, 1 = skip, 2 = close, -1 = none (local book coords). */
        public int pickGuide(double lx, double ly) {
            if (guideClose.contains(lx, ly)) return 2;
            if (guidePrimary.contains(lx, ly)) return 0;
            if (guideSkip.contains(lx, ly)) return 1;
            return -1;
        }
    }

    /** Compact native-book photo review layout with an exact 8:5 (216x135) proof aperture. */
    public static NativeReviewLayout nativeReview(int guiWidth, int guiHeight) {
        NativeBookFrame f = nativeBookFrame(guiWidth, guiHeight);
        int bl = f.bookLeft();
        int bt = f.bookTop();
        Box book = new Box(bl, bt, NATIVE_BOOK_W, NATIVE_BOOK_H);
        Box photoMat = new Box(bl + 20, bt + 20, 222, 141);
        Box photo = new Box(bl + 23, bt + 23, 216, 135);
        Box caption = new Box(bl + 20, bt + 166, 222, 46);
        int rx = bl + 250;
        int rw = 98;
        Box helpBtn = new Box(rx + rw - 14, bt + 15, 14, 14);
        Box closeBtn = new Box(bl + NATIVE_BOOK_W - 14, bt - 4, 18, 18);
        Box guideCard = new Box(rx, bt + 34, rw, 92);
        Box guideClose = new Box(guideCard.right() - 14, guideCard.y() + 3, 11, 11);
        Box guidePrimary = new Box(guideCard.right() - 48, guideCard.bottom() - 19, 44, 15);
        Box guideSkip = new Box(guideCard.x() + 4, guideCard.bottom() - 19, 38, 15);
        Box confirmBtn = new Box(rx, bt + 133, rw, 22);
        Box retakeBtn = new Box(rx, bt + 160, rw, 20);
        Box discardBtn = new Box(rx, bt + 185, rw, 19);
        return new NativeReviewLayout(
                f,
                book,
                photoMat,
                photo,
                caption,
                helpBtn,
                closeBtn,
                guideCard,
                guidePrimary,
                guideSkip,
                guideClose,
                confirmBtn,
                retakeBtn,
                discardBtn);
    }

    /** Computes brief shutter flash alpha (0.48 -> 0 over 210ms, disabled when reducedMotion). */
    public static float shutterFlashAlpha(long elapsedNs, boolean reducedMotion) {
        if (reducedMotion || elapsedNs < 0L || elapsedNs >= SHUTTER_FLASH_NS) {
            return 0f;
        }
        float t = elapsedNs / (float) SHUTTER_FLASH_NS;
        float easeOut = 1f - (1f - t) * (1f - t);
        return 0.48f * (1f - easeOut);
    }

    /** Computes smooth rule-of-thirds fade alpha given time since last camera movement. */
    public static float thirdsOpacity(
            boolean lockedOn, long msSinceMovement, boolean reducedMotion) {
        if (lockedOn) {
            return 0.85f;
        }
        if (reducedMotion) {
            return 0f;
        }
        if (msSinceMovement < 0L || msSinceMovement > 1600L) {
            return 0f;
        }
        if (msSinceMovement <= 900L) {
            return 0.72f;
        }
        float fade = (msSinceMovement - 900L) / 700f;
        return 0.72f * Math.max(0f, 1f - fade);
    }
}
