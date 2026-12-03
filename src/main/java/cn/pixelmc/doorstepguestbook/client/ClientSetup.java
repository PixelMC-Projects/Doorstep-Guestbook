package cn.pixelmc.doorstepguestbook.client;

import cn.pixelmc.doorstepguestbook.network.S2CGuestbookFeedbackPacket;
import cn.pixelmc.doorstepguestbook.network.S2COpenGuestbookPacket;
import cn.pixelmc.doorstepguestbook.registry.ModBlockEntities;

import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.IEventBus;

public final class ClientSetup {
    private ClientSetup() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(ClientSetup::onRegisterRenderers);
    }

    private static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(
                ModBlockEntities.GUESTBOOK.get(), GuestbookBlockEntityRenderer::new);
    }

    public static void handleOpenPacket(S2COpenGuestbookPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof GuestbookScreen existing
                && existing.getBlockPos().equals(packet.pos())) {
            existing.applyServerUpdate(packet);
        } else {
            mc.setScreen(new GuestbookScreen(packet));
        }
    }

    public static void handleFeedbackPacket(S2CGuestbookFeedbackPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof GuestbookScreen existing
                && existing.getBlockPos().equals(packet.pos())) {
            existing.showFeedback(packet.kind(), packet.detail());
        }
    }
}
