/* SPDX-License-Identifier: Apache-2.0 */
package cn.pixelmc.doorstepguestbook.client.camera;

import org.lwjgl.glfw.GLFW;

/** One owner per physical press, including repeats received after Escape or review closes. */
final class CameraKeys {
    enum Route {
        PASS,
        CONSUME,
        GRID,
        SHUTTER,
        EXIT,
        REVIEW,
        MOVE
    }

    private final boolean[] held = new boolean[GLFW.GLFW_KEY_LAST + 1];

    Route route(
            int key,
            int action,
            boolean framing,
            boolean aiming,
            boolean review,
            boolean movement) {
        boolean known = key >= 0 && key < held.length;
        boolean captured = known && held[key];
        if (known && action != GLFW.GLFW_REPEAT) held[key] = false;
        if (!framing && !review) {
            return captured && action != GLFW.GLFW_PRESS ? Route.CONSUME : Route.PASS;
        }
        if (review) {
            if (known && action == GLFW.GLFW_PRESS) held[key] = true;
            if (action == GLFW.GLFW_REPEAT) return Route.CONSUME;
            return switch (key) {
                case GLFW.GLFW_KEY_ESCAPE,
                                GLFW.GLFW_KEY_R,
                                GLFW.GLFW_KEY_SLASH,
                                GLFW.GLFW_KEY_TAB,
                                GLFW.GLFW_KEY_LEFT,
                                GLFW.GLFW_KEY_RIGHT,
                                GLFW.GLFW_KEY_UP,
                                GLFW.GLFW_KEY_DOWN,
                                GLFW.GLFW_KEY_ENTER,
                                GLFW.GLFW_KEY_KP_ENTER,
                                GLFW.GLFW_KEY_SPACE ->
                        Route.REVIEW;
                default -> Route.CONSUME;
            };
        }
        boolean command =
                switch (key) {
                    case GLFW.GLFW_KEY_ESCAPE,
                                    GLFW.GLFW_KEY_ENTER,
                                    GLFW.GLFW_KEY_KP_ENTER,
                                    GLFW.GLFW_KEY_F,
                                    GLFW.GLFW_KEY_G ->
                            true;
                    default -> false;
                };
        if (action == GLFW.GLFW_REPEAT) return Route.CONSUME;
        if (!command && movement) return Route.MOVE;
        if (action != GLFW.GLFW_PRESS) return Route.CONSUME;
        if (known) held[key] = true;
        if (key == GLFW.GLFW_KEY_ESCAPE) return Route.EXIT;
        if (!aiming) return Route.CONSUME;
        return switch (key) {
            case GLFW.GLFW_KEY_G -> Route.GRID;
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_F -> Route.SHUTTER;
            default -> Route.CONSUME;
        };
    }
}
