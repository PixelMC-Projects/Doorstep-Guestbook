package cn.pixelmc.doorstepguestbook.registry;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.blockentity.GuestbookBlockEntity;

import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModBlockEntities {
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(
                    ForgeRegistries.BLOCK_ENTITY_TYPES, DoorstepGuestbookMod.MOD_ID);

    public static final RegistryObject<BlockEntityType<GuestbookBlockEntity>> GUESTBOOK =
            BLOCK_ENTITIES.register(
                    "guestbook",
                    () ->
                            BlockEntityType.Builder.of(
                                            GuestbookBlockEntity::new, ModBlocks.allBlocksArray())
                                    .build(null));

    private ModBlockEntities() {}

    public static void register(IEventBus bus) {
        BLOCK_ENTITIES.register(bus);
    }
}
