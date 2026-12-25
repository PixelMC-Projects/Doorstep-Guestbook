package cn.pixelmc.doorstepguestbook.client.guide;

/**
 * Optional client-only reflection bridge to {@code com.pixelmc.hub.client.HubGuideAccess}.
 *
 * <p>Never creates a compile-time dependency on PixelMCPlayerHub and never copies Hub preference
 * files. When the Hub mod is absent, {@link #suggest(String)} safely returns {@code false} so
 * manual guide controls remain available without auto-launching.
 */
public final class DoorstepGuideBridge {
    private static final String HUB_GUIDE_CLASS = "com.pixelmc.hub.client.HubGuideAccess";
    private static final String HUB_BOOTSTRAP_CLASS = "com.pixelmc.hub.client.ClientBootstrap";

    private DoorstepGuideBridge() {}

    public static boolean suggest(String topic) {
        if (topic == null || topic.isBlank()) {
            return false;
        }
        try {
            Class<?> api =
                    Class.forName(
                            HUB_GUIDE_CLASS, false, DoorstepGuideBridge.class.getClassLoader());
            Object res = api.getMethod("suggest", String.class).invoke(null, topic);
            return Boolean.TRUE.equals(res);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return false;
        }
    }

    public static void complete(String topic) {
        if (topic == null || topic.isBlank()) {
            return;
        }
        try {
            Class<?> api =
                    Class.forName(
                            HUB_GUIDE_CLASS, false, DoorstepGuideBridge.class.getClassLoader());
            api.getMethod("complete", String.class).invoke(null, topic);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // Standalone guestbook safely ignores completion when Hub is absent.
        }
    }

    public static boolean reducedMotion() {
        try {
            Class<?> api =
                    Class.forName(
                            HUB_GUIDE_CLASS, false, DoorstepGuideBridge.class.getClassLoader());
            Object res = api.getMethod("reducedMotion").invoke(null);
            if (res instanceof Boolean value) {
                return value;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // Fall through to legacy optional ClientBootstrap preference if present.
        }
        try {
            Class<?> legacy =
                    Class.forName(
                            HUB_BOOTSTRAP_CLASS, false, DoorstepGuideBridge.class.getClassLoader());
            Object res = legacy.getMethod("prefersReducedMotion").invoke(null);
            return Boolean.TRUE.equals(res);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return false;
        }
    }
}
