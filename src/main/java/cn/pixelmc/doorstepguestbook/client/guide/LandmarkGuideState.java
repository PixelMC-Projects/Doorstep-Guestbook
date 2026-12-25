package cn.pixelmc.doorstepguestbook.client.guide;

import java.util.List;

/**
 * Pure client-side state machine and truthful step catalog for Doorstep Guestbook in-page guidance
 * ({@code guestbook} owner landmark tab and {@code camera} remote viewfinder / photo review).
 *
 * <p>Completion contract: {@link DoorstepGuideBridge#complete(String)} is invoked ONLY when the
 * player explicitly finishes the final step or clicks Skip. Closing via X, Esc, manual toggle-off,
 * or invite timeout never marks the topic complete.
 */
public final class LandmarkGuideState {
    public static final String TOPIC_GUESTBOOK = "guestbook";
    public static final String TOPIC_CAMERA = "camera";

    public static final long INVITE_DURATION_MS = 7500L;

    public enum Phase {
        HIDDEN,
        INVITE,
        ACTIVE
    }

    public enum Anchor {
        CAMERA,
        STAMP_AND_COPY,
        PUBLISH
    }

    public record Step(Anchor anchor, String title, String body) {}

    public record GuestbookContext(
            boolean ownerOrAdmin,
            boolean landmarkTabVisible,
            boolean viewingLandmarkTab,
            boolean readOnly,
            boolean remoteCameraAvailable,
            boolean hasPhoto,
            boolean registered) {
        public boolean eligible() {
            return ownerOrAdmin && landmarkTabVisible && viewingLandmarkTab && !readOnly;
        }
    }

    private final String topic;
    private Phase phase = Phase.HIDDEN;
    private int stepIndex = 0;
    private long inviteShownAtMs = 0L;
    private boolean offeredThisSession = false;

    public LandmarkGuideState(String topic) {
        this.topic = topic;
    }

    public String topic() {
        return topic;
    }

    public Phase phase() {
        return phase;
    }

    public int stepIndex() {
        return stepIndex;
    }

    public boolean isHidden() {
        return phase == Phase.HIDDEN;
    }

    public boolean isInviteVisible(long nowMs) {
        if (phase != Phase.INVITE) {
            return false;
        }
        if (nowMs - inviteShownAtMs >= INVITE_DURATION_MS) {
            phase = Phase.HIDDEN;
            return false;
        }
        return true;
    }

    public boolean isActive() {
        return phase == Phase.ACTIVE;
    }

    /** Offers a brief non-blocking entry hint at most once per screen open when Hub suggests it. */
    public void maybeOffer(boolean eligible, long nowMs) {
        if (!eligible) {
            if (phase != Phase.HIDDEN) {
                phase = Phase.HIDDEN;
            }
            return;
        }
        if (offeredThisSession || phase != Phase.HIDDEN) {
            return;
        }
        offeredThisSession = true;
        if (DoorstepGuideBridge.suggest(topic)) {
            phase = Phase.INVITE;
            inviteShownAtMs = nowMs;
        }
    }

    /** Opens the step card manually (always allowed when eligible, even after prior completion). */
    public void openManual(boolean eligible) {
        if (!eligible) {
            phase = Phase.HIDDEN;
            return;
        }
        stepIndex = 0;
        phase = Phase.ACTIVE;
    }

    /** Toggles manual help on/off. Collapsing never marks completion. */
    public void toggleManual(boolean eligible) {
        if (!eligible) {
            phase = Phase.HIDDEN;
            return;
        }
        if (phase == Phase.ACTIVE) {
            dismissWithoutComplete();
        } else {
            openManual(true);
        }
    }

    /** Dismisses invite or active card via X, Esc, or toggle without calling complete(). */
    public void dismissWithoutComplete() {
        phase = Phase.HIDDEN;
    }

    /** Advances to the next step, or finishes and calls complete() on the final step. */
    public boolean nextOrFinish(int stepCount) {
        if (phase != Phase.ACTIVE) {
            return false;
        }
        int last = Math.max(0, stepCount - 1);
        if (stepIndex < last) {
            stepIndex++;
            return false;
        }
        phase = Phase.HIDDEN;
        stepIndex = 0;
        DoorstepGuideBridge.complete(topic);
        return true;
    }

    /**
     * Explicitly skips the guide from either the invite strip or active card, calling complete().
     */
    public void skip() {
        if (phase == Phase.HIDDEN) {
            return;
        }
        phase = Phase.HIDDEN;
        stepIndex = 0;
        DoorstepGuideBridge.complete(topic);
    }

    /** Resets transient session state when switching desks or closing the screen. */
    public void resetSession() {
        phase = Phase.HIDDEN;
        stepIndex = 0;
        inviteShownAtMs = 0L;
        offeredThisSession = false;
    }

    /**
     * Builds the truthful 3-step owner landmark guide reflecting actual server capability & state.
     */
    public static List<Step> guestbookSteps(GuestbookContext ctx) {
        String step1Body;
        if (ctx.remoteCameraAvailable()) {
            step1Body =
                    ctx.hasPhoto()
                            ? "点「远程重拍」可随时换图并直绑原台。「附图:开/关」可切换仅用印章展示，原照草稿仍会保留。"
                            : "点「开启远程取景」可以走远找角度（不限距离），拍完支持原地重拍。照片只在点「确认使用」后才上传并绑回原台，没登记前不会公开。";
        } else {
            step1Body = "当前服务器未启用远程取景，可直接选一枚风物印章作为地标封面展示。";
        }
        String step2Body = "左页填地标名称与邀约寄语，附近的传石或路标选填。右页挑风物印章。翻页或出门拍照时，写好的草稿都会自动留着。";
        String step3Body =
                ctx.registered()
                        ? "改完点「保存修改」同步到手册。已公开附图的地标重拍确认后会直接换新图，纯印章地标重拍则保留为草稿。点「撤下地标」只移出手册，不删来客台留言。"
                        : "点「登记为旅人地标」才会放进旅人手册。若关掉「附图」只用印章登记，以后重拍的新照也只会存在草稿里，开启「附图」并保存后才公开。";
        return List.of(
                new Step(
                        Anchor.CAMERA,
                        ctx.remoteCameraAvailable() ? "拍张实景，或只挑印章" : "挑枚风物印章",
                        step1Body),
                new Step(Anchor.STAMP_AND_COPY, "填好寄语，挑枚风物印章", step2Body),
                new Step(Anchor.PUBLISH, "登记才公开，撤下不删留言", step3Body));
    }

    public static String cameraViewfinderHintLine() {
        return "不限距离，放心走远取景 · 只有点「确认使用」才会上传到原台";
    }

    public static String cameraReviewHelpTitle() {
        return "照片确认说明";
    }

    public static String cameraReviewHelpBody() {
        return "点「确认使用」才会上传并在本地留一份。已公开附图的地标会直接换图，其余只存草稿。不满意按 R 就能原地重拍。";
    }

    public static String cameraReviewHelpFooterHint() {
        return "点顶栏 ? 可随时开关 · 按 Esc 直接放弃";
    }
}
