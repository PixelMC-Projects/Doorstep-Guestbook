/* SPDX-License-Identifier: Apache-2.0 */
package cn.pixelmc.doorstepguestbook.client.camera.mixin;

import cn.pixelmc.doorstepguestbook.client.camera.LandmarkCameraController;

import net.minecraft.client.KeyboardHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** InputEvent.Key is a non-cancellable notification AFTER KeyMapping.click. Intercept before
 * either is visible, and only on the game window for the lifetime of the camera.
 * Explicit Mojmap and Forge SRG targets cover both launch modes without a generated refmap. */
@Mixin(value = KeyboardHandler.class, priority = 1100)
abstract class CameraKeyboardMixin {
    @Inject(
            method = {"keyPress(JIIII)V", "m_90893_(JIIII)V"},
            at = @At("HEAD"),
            cancellable = true,
            remap = false)
    private void doorstepguestbook$cameraKey(
            long window, int key, int scan, int action, int mods, CallbackInfo event) {
        if (LandmarkCameraController.routeKey(window, key, scan, action, mods)) event.cancel();
    }
}
