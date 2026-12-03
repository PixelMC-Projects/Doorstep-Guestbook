package cn.pixelmc.doorstepguestbook.client;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.blockentity.GuestbookBlockEntity;
import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.EnumMap;
import java.util.Map;

/**
 * Renders live micro-animations cleanly layered onto the static vanilla block model:
 *
 * <ul>
 *   <li>The 1:1 vanilla pixel quill resting in the inkwell, subtly bobbing when opened, and lifting
 *       to write graceful strokes across the page when a visitor signs.
 *   <li>A dynamic turning parchment page that arcs smoothly across the spine when opened or signed
 *       (never floating statically at rest).
 * </ul>
 */
public final class GuestbookBlockEntityRenderer
        implements BlockEntityRenderer<GuestbookBlockEntity> {

    private static final Map<GuestbookWood, ResourceLocation> DETAIL_TEXTURES =
            new EnumMap<>(GuestbookWood.class);

    static {
        for (GuestbookWood wood : GuestbookWood.values()) {
            DETAIL_TEXTURES.put(
                    wood,
                    ResourceLocation.fromNamespaceAndPath(
                            DoorstepGuestbookMod.MOD_ID,
                            "textures/block/guestbook_details_" + wood.getId() + ".png"));
        }
    }

    public GuestbookBlockEntityRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public void render(
            GuestbookBlockEntity be,
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource buffer,
            int packedLight,
            int packedOverlay) {
        ResourceLocation tex =
                DETAIL_TEXTURES.getOrDefault(be.getWood(), DETAIL_TEXTURES.get(GuestbookWood.OAK));
        VertexConsumer consumer = buffer.getBuffer(RenderType.entityCutoutNoCull(tex));

        poseStack.pushPose();
        // Rotate around block center to match blockstate facing (north=0, east=-90, south=180,
        // west=+90)
        poseStack.translate(0.5F, 0.0F, 0.5F);
        poseStack.mulPose(Axis.YP.rotationDegrees(facingDegrees(be.getFacing())));
        poseStack.translate(-0.5F, 0.0F, -0.5F);

        float open = be.getOpenProgress(partialTick);
        float write = be.getWriteProgress(partialTick);
        float flip = be.getFlipProgress(partialTick);
        float age = be.getClientTickAge() + partialTick;

        renderAnimatedQuill(be.getStyle(), open, write, age, poseStack, consumer, packedLight);
        if (flip > 0.005F && flip < 0.995F) {
            renderTurningPage(be.getStyle(), flip, poseStack, consumer, packedLight);
        }

        poseStack.popPose();
    }

    private void renderAnimatedQuill(
            GuestbookStyle style,
            float open,
            float write,
            float age,
            PoseStack poseStack,
            VertexConsumer consumer,
            int light) {
        // Exact inkwell rest anchor & target writing anchor over right page (in 1/16 block units)
        float restX;
        float restY;
        float restZ;
        float idleYaw;
        float writeX;
        float writeY;
        float writeZ;
        switch (style) {
            case PEDESTAL -> {
                restX = 12.75F / 16.0F;
                restY = 16.0F / 16.0F;
                restZ = 10.0F / 16.0F;
                idleYaw = -22.5F;
                writeX = 4.2F / 16.0F;
                writeY = 14.85F / 16.0F;
                writeZ = 8.2F / 16.0F;
            }
            case WALL -> {
                restX = 12.6F / 16.0F;
                restY = 10.5F / 16.0F;
                restZ = 12.5F / 16.0F;
                idleYaw = 22.5F;
                writeX = 4.4F / 16.0F;
                writeY = 9.35F / 16.0F;
                writeZ = 10.3F / 16.0F;
            }
            default -> { // TABLETOP
                restX = 12.5F / 16.0F;
                restY = 4.75F / 16.0F;
                restZ = 10.0F / 16.0F;
                idleYaw = -22.5F;
                writeX = 4.5F / 16.0F;
                writeY = 3.05F / 16.0F;
                writeZ = 8.0F / 16.0F;
            }
        }

        float smoothWrite = write * write * (3.0F - 2.0F * write);
        float arcLift = Mth.sin(smoothWrite * Mth.PI) * (2.6F / 16.0F);
        float idleBob = open * Mth.sin(age * 0.14F) * (0.28F / 16.0F);

        float scribbleX = 0.0F;
        float scribbleZ = 0.0F;
        float scribbleTilt = 0.0F;
        if (write > 0.35F) {
            float strength = (write - 0.35F) / 0.65F;
            scribbleX = Mth.sin(age * 0.65F) * (1.2F / 16.0F) * strength;
            scribbleZ = Mth.cos(age * 0.32F) * (1.5F / 16.0F) * strength;
            scribbleTilt = Mth.sin(age * 0.65F) * 14.0F * strength;
        }

        float x = Mth.lerp(smoothWrite, restX, writeX) + scribbleX;
        float y = Mth.lerp(smoothWrite, restY, writeY) + arcLift + idleBob;
        float z = Mth.lerp(smoothWrite, restZ, writeZ) + scribbleZ;

        poseStack.pushPose();
        poseStack.translate(x, y, z);
        poseStack.mulPose(Axis.YP.rotationDegrees(Mth.lerp(smoothWrite, idleYaw, -18.0F)));
        if (scribbleTilt != 0.0F) {
            poseStack.mulPose(Axis.ZP.rotationDegrees(scribbleTilt));
        }

        // Exact 5x6 vanilla pixel feather plane centered at nib (col 0 = [-0.5..+0.5] around pivot)
        float x0 = -0.5F / 16.0F;
        float x1 = 4.5F / 16.0F;
        float y0 = 0.0F;
        float y1 = 6.0F / 16.0F;
        float u0 = 32.0F / 64.0F;
        float u1 = 37.0F / 64.0F;
        float v0 = 16.0F / 64.0F;
        float v1 = 22.0F / 64.0F;

        Matrix4f mat = poseStack.last().pose();
        Matrix3f norm = poseStack.last().normal();
        // Front face (+z)
        consumer.vertex(mat, x0, y1, 0.0F)
                .color(255, 255, 255, 255)
                .uv(u0, v0)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(norm, 0, 0, 1)
                .endVertex();
        consumer.vertex(mat, x0, y0, 0.0F)
                .color(255, 255, 255, 255)
                .uv(u0, v1)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(norm, 0, 0, 1)
                .endVertex();
        consumer.vertex(mat, x1, y0, 0.0F)
                .color(255, 255, 255, 255)
                .uv(u1, v1)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(norm, 0, 0, 1)
                .endVertex();
        consumer.vertex(mat, x1, y1, 0.0F)
                .color(255, 255, 255, 255)
                .uv(u1, v0)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(norm, 0, 0, 1)
                .endVertex();
        poseStack.popPose();
    }

    private void renderTurningPage(
            GuestbookStyle style,
            float flipProgress,
            PoseStack poseStack,
            VertexConsumer consumer,
            int light) {
        float pivotX;
        float pivotY;
        float pivotZ;
        float tiltX;
        float pageW;
        float pageLen;
        switch (style) {
            case PEDESTAL -> {
                pivotX = 5.75F / 16.0F;
                pivotY = 12.5F / 16.0F;
                pivotZ = 8.0F / 16.0F;
                tiltX = -22.5F;
                pageW = 3.85F / 16.0F;
                pageLen = 7.4F / 16.0F;
            }
            case WALL -> {
                pivotX = 6.0F / 16.0F;
                pivotY = 7.25F / 16.0F;
                pivotZ = 10.5F / 16.0F;
                tiltX = -22.5F;
                pageW = 3.8F / 16.0F;
                pageLen = 6.5F / 16.0F;
            }
            default -> { // TABLETOP
                pivotX = 6.25F / 16.0F;
                pivotY = 2.9F / 16.0F;
                pivotZ = 8.0F / 16.0F;
                tiltX = 0.0F;
                pageW = 3.85F / 16.0F;
                pageLen = 7.4F / 16.0F;
            }
        }

        float eased = flipProgress * flipProgress * (3.0F - 2.0F * flipProgress);
        float angleDeg = eased * 180.0F;

        poseStack.pushPose();
        poseStack.translate(pivotX, pivotY, pivotZ);
        if (tiltX != 0.0F) {
            poseStack.mulPose(Axis.XP.rotationDegrees(tiltX));
            // Offset up to page surface in lectern-local space
            float surfaceOffset =
                    style == GuestbookStyle.PEDESTAL ? (2.15F / 16.0F) : (1.85F / 16.0F);
            float zOffset = style == GuestbookStyle.WALL ? (-0.2F / 16.0F) : 0.0F;
            poseStack.translate(0.0F, surfaceOffset, zOffset);
        }
        poseStack.mulPose(Axis.ZP.rotationDegrees(angleDeg));

        float halfLen = pageLen * 0.5F;
        float u0 = 16.0F / 64.0F;
        float u1 = 20.0F / 64.0F;
        float v0 = 0.0F;
        float v1 = 8.0F / 64.0F;

        Matrix4f mat = poseStack.last().pose();
        Matrix3f norm = poseStack.last().normal();
        // Subtle lift y=0.005 so turning sheet clears static page cleanly
        float y = 0.005F;
        consumer.vertex(mat, 0.0F, y, -halfLen)
                .color(255, 255, 255, 255)
                .uv(u0, v0)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(norm, 0, 1, 0)
                .endVertex();
        consumer.vertex(mat, 0.0F, y, halfLen)
                .color(255, 255, 255, 255)
                .uv(u0, v1)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(norm, 0, 1, 0)
                .endVertex();
        consumer.vertex(mat, pageW, y, halfLen)
                .color(255, 255, 255, 255)
                .uv(u1, v1)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(norm, 0, 1, 0)
                .endVertex();
        consumer.vertex(mat, pageW, y, -halfLen)
                .color(255, 255, 255, 255)
                .uv(u1, v0)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(norm, 0, 1, 0)
                .endVertex();

        poseStack.popPose();
    }

    private static float facingDegrees(Direction facing) {
        return switch (facing) {
            case EAST -> -90.0F;
            case SOUTH -> 180.0F;
            case WEST -> 90.0F;
            default -> 0.0F;
        };
    }
}
