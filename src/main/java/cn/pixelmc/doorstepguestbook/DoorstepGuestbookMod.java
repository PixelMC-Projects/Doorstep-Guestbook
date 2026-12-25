package cn.pixelmc.doorstepguestbook;

import cn.pixelmc.doorstepguestbook.client.ClientSetup;
import cn.pixelmc.doorstepguestbook.config.GuestbookServerConfig;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkNetwork;
import cn.pixelmc.doorstepguestbook.network.ModNetwork;
import cn.pixelmc.doorstepguestbook.registry.ModBlockEntities;
import cn.pixelmc.doorstepguestbook.registry.ModBlocks;
import cn.pixelmc.doorstepguestbook.registry.ModCreativeTabs;
import cn.pixelmc.doorstepguestbook.registry.ModItems;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod(DoorstepGuestbookMod.MOD_ID)
public final class DoorstepGuestbookMod {
    public static final String MOD_ID = "doorstepguestbook";

    public DoorstepGuestbookMod(FMLJavaModLoadingContext context) {
        IEventBus modBus = context.getModEventBus();
        ModBlocks.register(modBus);
        ModItems.register(modBus);
        ModBlockEntities.register(modBus);
        ModCreativeTabs.register(modBus);

        context.registerConfig(ModConfig.Type.SERVER, GuestbookServerConfig.SPEC);

        modBus.addListener(this::onCommonSetup);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientSetup.register(modBus));
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(
                () -> {
                    ModNetwork.register();
                    LandmarkNetwork.register();
                });
    }
}
