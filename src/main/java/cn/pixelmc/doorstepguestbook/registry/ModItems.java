package cn.pixelmc.doorstepguestbook.registry;

import cn.pixelmc.doorstepguestbook.DoorstepGuestbookMod;
import cn.pixelmc.doorstepguestbook.block.AbstractGuestbookBlock;
import cn.pixelmc.doorstepguestbook.model.GuestbookData;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

public final class ModItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, DoorstepGuestbookMod.MOD_ID);

    private static final Map<String, RegistryObject<Item>> ALL_ORDERED = new LinkedHashMap<>();

    static {
        for (RegistryObject<AbstractGuestbookBlock> blockObj : ModBlocks.all()) {
            String path = blockObj.getId().getPath();
            RegistryObject<Item> itemObj =
                    ITEMS.register(
                            path,
                            () ->
                                    new GuestbookBlockItem(
                                            blockObj.get(), new Item.Properties().stacksTo(16)));
            ALL_ORDERED.put(path, itemObj);
        }
    }

    private ModItems() {}

    public static Collection<RegistryObject<Item>> all() {
        return ALL_ORDERED.values();
    }

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
    }

    private static final class GuestbookBlockItem extends BlockItem {
        GuestbookBlockItem(AbstractGuestbookBlock block, Properties properties) {
            super(block, properties);
        }

        @Override
        public void appendHoverText(
                ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
            super.appendHoverText(stack, level, tooltip, flag);
            CompoundTag blockEntityTag = BlockItem.getBlockEntityData(stack);
            if (blockEntityTag == null || !blockEntityTag.contains(GuestbookData.ROOT_TAG)) {
                tooltip.add(
                        Component.translatable("tooltip.doorstepguestbook.empty")
                                .withStyle(ChatFormatting.GRAY));
                return;
            }
            GuestbookData data =
                    GuestbookData.fromTag(blockEntityTag.getCompound(GuestbookData.ROOT_TAG));
            if (!data.getTitle().isEmpty()) {
                tooltip.add(
                        Component.literal("“" + data.getTitle() + "”")
                                .withStyle(ChatFormatting.GOLD));
            }
            if (!data.getOwnerName().isEmpty()) {
                tooltip.add(
                        Component.translatable(
                                        "tooltip.doorstepguestbook.owner", data.getOwnerName())
                                .withStyle(ChatFormatting.GRAY));
            }
            tooltip.add(
                    Component.translatable(
                                    "tooltip.doorstepguestbook.entries",
                                    data.getEntries().size(),
                                    data.getUnreadCount())
                            .withStyle(ChatFormatting.DARK_AQUA));
        }
    }
}
