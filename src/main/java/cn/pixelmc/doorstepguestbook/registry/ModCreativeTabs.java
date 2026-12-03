package cn.pixelmc.doorstepguestbook.registry;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

public final class ModCreativeTabs {
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, DoorstepGuestbookMod.MOD_ID);

    public static final RegistryObject<CreativeModeTab> MAIN =
            TABS.register(
                    "main",
                    () ->
                            CreativeModeTab.builder()
                                    .title(
                                            Component.translatable(
                                                    "itemGroup.doorstepguestbook.main"))
                                    .icon(
                                            () ->
                                                    new ItemStack(
                                                            ModBlocks.get(
                                                                            GuestbookStyle.TABLETOP,
                                                                            GuestbookWood.OAK)
                                                                    .get()))
                                    .displayItems(
                                            (params, output) -> {
                                                for (RegistryObject<Item> item : ModItems.all()) {
                                                    output.accept(item.get());
                                                }
                                            })
                                    .build());

    private ModCreativeTabs() {}

    public static void register(IEventBus bus) {
        TABS.register(bus);
    }
}
