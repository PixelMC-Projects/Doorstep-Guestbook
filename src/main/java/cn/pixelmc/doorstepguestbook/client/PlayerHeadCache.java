package cn.pixelmc.doorstepguestbook.client;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight client-side 2D Minecraft player head resolver with non-blocking skin lookup, graceful
 * fallback to default skins, and vintage parchment portrait framing.
 */
public final class PlayerHeadCache {
    private static final Map<UUID, ResourceLocation> SKIN_CACHE = new ConcurrentHashMap<>();
    private static final Map<UUID, Boolean> REQUESTED = new ConcurrentHashMap<>();

    private PlayerHeadCache() {}

    public static ResourceLocation getSkin(UUID uuid, String name) {
        if (uuid == null) {
            return DefaultPlayerSkin.getDefaultSkin();
        }
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener connection = mc.getConnection();
        if (connection != null) {
            PlayerInfo info = connection.getPlayerInfo(uuid);
            if (info != null) {
                ResourceLocation live = info.getSkinLocation();
                SKIN_CACHE.put(uuid, live);
                return live;
            }
        }
        ResourceLocation cached = SKIN_CACHE.get(uuid);
        if (cached != null) {
            return cached;
        }
        if (REQUESTED.putIfAbsent(uuid, Boolean.TRUE) == null) {
            GameProfile profile = new GameProfile(uuid, name == null ? "" : name);
            mc.getSkinManager()
                    .registerSkins(
                            profile,
                            (type, location, texture) -> {
                                if (type == MinecraftProfileTexture.Type.SKIN) {
                                    SKIN_CACHE.put(uuid, location);
                                }
                            },
                            true);
        }
        return DefaultPlayerSkin.getDefaultSkin(uuid);
    }

    /**
     * Draws a crisp 2D player face seated inside the handcrafted vintage portrait frame from {@code
     * widgets.png} (24x24 owner frame with 18x18 window, or 20x20 visitor frame with 14x14 window).
     */
    public static void drawFramedHead(
            GuiGraphics graphics,
            UUID uuid,
            String name,
            int frameX,
            int frameY,
            boolean ownerFrame) {
        int headSize = ownerFrame ? 18 : 14;
        drawRawHead(graphics, uuid, name, frameX + 3, frameY + 3, headSize);
        GuestbookUiAtlas.drawAvatarFrame(graphics, frameX, frameY, ownerFrame);
    }

    public static void drawHead(
            GuiGraphics graphics, UUID uuid, String name, int x, int y, int size) {
        drawRawHead(graphics, uuid, name, x, y, size);
    }

    private static void drawRawHead(
            GuiGraphics graphics, UUID uuid, String name, int x, int y, int size) {
        ResourceLocation skin = getSkin(uuid, name);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        // Base face (8x8 at 8,8 on 64x64 skin sheet)
        graphics.blit(skin, x, y, size, size, 8.0F, 8.0F, 8, 8, 64, 64);
        // Hat overlay (8x8 at 40,8 on 64x64 skin sheet)
        graphics.blit(skin, x, y, size, size, 40.0F, 8.0F, 8, 8, 64, 64);
    }
}
