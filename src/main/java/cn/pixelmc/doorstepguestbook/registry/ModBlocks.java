package cn.pixelmc.doorstepguestbook.registry;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.block.AbstractGuestbookBlock;
import cn.pixelmc.doorstepguestbook.block.PedestalGuestbookBlock;
import cn.pixelmc.doorstepguestbook.block.TabletopGuestbookBlock;
import cn.pixelmc.doorstepguestbook.block.WallGuestbookBlock;
import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

public final class ModBlocks {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, DoorstepGuestbookMod.MOD_ID);

    private static final Map<
                    GuestbookStyle, Map<GuestbookWood, RegistryObject<AbstractGuestbookBlock>>>
            BY_VARIANT = new EnumMap<>(GuestbookStyle.class);
    private static final Map<String, RegistryObject<AbstractGuestbookBlock>> ALL_ORDERED =
            new LinkedHashMap<>();

    static {
        for (GuestbookStyle style : GuestbookStyle.values()) {
            Map<GuestbookWood, RegistryObject<AbstractGuestbookBlock>> byWood =
                    new EnumMap<>(GuestbookWood.class);
            BY_VARIANT.put(style, byWood);
            for (GuestbookWood wood : GuestbookWood.values()) {
                String path = wood.blockPath(style);
                RegistryObject<AbstractGuestbookBlock> registered =
                        BLOCKS.register(path, () -> createBlock(style, wood));
                byWood.put(wood, registered);
                ALL_ORDERED.put(path, registered);
            }
        }
    }

    private ModBlocks() {}

    private static AbstractGuestbookBlock createBlock(GuestbookStyle style, GuestbookWood wood) {
        BlockBehaviour.Properties props =
                BlockBehaviour.Properties.of()
                        .mapColor(mapColorFor(wood))
                        .strength(2.0F, 3.0F)
                        .sound(
                                wood == GuestbookWood.BAMBOO
                                        ? SoundType.BAMBOO_WOOD
                                        : SoundType.WOOD)
                        .noOcclusion();
        return switch (style) {
            case TABLETOP -> new TabletopGuestbookBlock(wood, props);
            case PEDESTAL -> new PedestalGuestbookBlock(wood, props);
            case WALL -> new WallGuestbookBlock(wood, props);
        };
    }

    private static MapColor mapColorFor(GuestbookWood wood) {
        return switch (wood) {
            case OAK -> MapColor.WOOD;
            case SPRUCE -> MapColor.PODZOL;
            case BIRCH -> MapColor.SAND;
            case DARK_OAK -> MapColor.COLOR_BROWN;
            case CHERRY -> MapColor.TERRACOTTA_WHITE;
            case BAMBOO -> MapColor.COLOR_YELLOW;
        };
    }

    public static RegistryObject<AbstractGuestbookBlock> get(
            GuestbookStyle style, GuestbookWood wood) {
        return BY_VARIANT.get(style).get(wood);
    }

    public static Collection<RegistryObject<AbstractGuestbookBlock>> all() {
        return ALL_ORDERED.values();
    }

    public static Block[] allBlocksArray() {
        return ALL_ORDERED.values().stream().map(RegistryObject::get).toArray(Block[]::new);
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
    }
}
