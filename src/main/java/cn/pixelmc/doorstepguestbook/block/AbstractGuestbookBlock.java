package cn.pixelmc.doorstepguestbook.block;

import cn.pixelmc.doorstepguestbook.blockentity.GuestbookBlockEntity;
import cn.pixelmc.doorstepguestbook.config.GuestbookServerConfig;
import cn.pixelmc.doorstepguestbook.landmark.LandmarkServerRuntime;
import cn.pixelmc.doorstepguestbook.model.GuestbookData;
import cn.pixelmc.doorstepguestbook.model.GuestbookRules;
import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;
import cn.pixelmc.doorstepguestbook.registry.ModBlockEntities;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

public abstract class AbstractGuestbookBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;

    private final GuestbookStyle style;
    private final GuestbookWood wood;

    protected AbstractGuestbookBlock(
            GuestbookStyle style, GuestbookWood wood, Properties properties) {
        super(properties);
        this.style = style;
        this.wood = wood;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    public GuestbookStyle getStyle() {
        return style;
    }

    public GuestbookWood getWood() {
        return wood;
    }

    protected abstract VoxelShape shapeFor(Direction facing);

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public VoxelShape getShape(
            BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapeFor(state.getValue(FACING));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new GuestbookBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return createTickerHelper(
                    type, ModBlockEntities.GUESTBOOK.get(), GuestbookBlockEntity::clientTick);
        }
        return createTickerHelper(
                type, ModBlockEntities.GUESTBOOK.get(), GuestbookBlockEntity::serverTick);
    }

    @Override
    public void setPlacedBy(
            Level level,
            BlockPos pos,
            BlockState state,
            @Nullable LivingEntity placer,
            ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || !(placer instanceof Player player)) {
            return;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof GuestbookBlockEntity guestbook) {
            guestbook.initializeOwnerIfUnset(player);
        }
    }

    @Override
    public void onRemove(
            BlockState state,
            Level level,
            BlockPos pos,
            BlockState newState,
            boolean isMoving) {
        if (!level.isClientSide
                && !state.is(newState.getBlock())
                && level instanceof ServerLevel serverLevel) {
            BlockEntity be = level.getBlockEntity(pos);
            java.util.UUID deskId =
                    be instanceof GuestbookBlockEntity guestbook
                            ? guestbook.getData().getDeskId()
                            : null;
            LandmarkServerRuntime.current()
                    .ifPresent(rt -> rt.onDeskRemoved(serverLevel, pos, deskId));
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    @Override
    public InteractionResult use(
            BlockState state,
            Level level,
            BlockPos pos,
            Player player,
            InteractionHand hand,
            BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            BlockEntity be = level.getBlockEntity(pos);
            if (be instanceof GuestbookBlockEntity guestbook) {
                guestbook.openForPlayer(serverPlayer);
            }
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void attack(BlockState state, Level level, BlockPos pos, Player player) {
        super.attack(state, level, pos, player);
        if (!level.isClientSide && isBreakProtectedFrom(level, pos, player)) {
            player.displayClientMessage(
                    Component.translatable("message.doorstepguestbook.protected_break"), true);
        }
    }

    @Override
    public float getDestroyProgress(
            BlockState state, Player player, BlockGetter level, BlockPos pos) {
        if (isBreakProtectedFrom(level, pos, player)) {
            return 0.0F;
        }
        return super.getDestroyProgress(state, player, level, pos);
    }

    private boolean isBreakProtectedFrom(BlockGetter level, BlockPos pos, Player player) {
        if (player.isCreative()) {
            return false;
        }
        boolean ownerOnly = true;
        try {
            ownerOnly = GuestbookServerConfig.OWNER_ONLY_BREAK.get();
        } catch (IllegalStateException ignored) {
            // Config not loaded yet on client side; default safe.
        }
        if (!ownerOnly) {
            return false;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof GuestbookBlockEntity guestbook)) {
            return false;
        }
        if (guestbook.getData().getOwnerUuid() == null) {
            return false;
        }
        boolean isAdmin = player.hasPermissions(2);
        return !GuestbookRules.isOwnerOrAdmin(
                player.getUUID(), isAdmin, guestbook.getData().getOwnerUuid());
    }

    @Override
    public ItemStack getCloneItemStack(
            BlockState state, HitResult target, BlockGetter level, BlockPos pos, Player player) {
        ItemStack stack = super.getCloneItemStack(state, target, level, pos, player);
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof GuestbookBlockEntity guestbook) {
            CompoundTag beTag = new CompoundTag();
            beTag.put(GuestbookData.ROOT_TAG, guestbook.getData().toTag());
            BlockItem.setBlockEntityData(stack, ModBlockEntities.GUESTBOOK.get(), beTag);
        }
        return stack;
    }

    /** Utility to rotate a North-facing VoxelShape around Y to East/South/West. */
    protected static VoxelShape rotateShape(Direction to, VoxelShape northShape) {
        int turns =
                switch (to) {
                    case EAST -> 1;
                    case SOUTH -> 2;
                    case WEST -> 3;
                    default -> 0;
                };
        VoxelShape current = northShape;
        for (int i = 0; i < turns; i++) {
            VoxelShape[] buffer = new VoxelShape[] {Shapes.empty()};
            current.forAllBoxes(
                    (minX, minY, minZ, maxX, maxY, maxZ) ->
                            buffer[0] =
                                    Shapes.or(
                                            buffer[0],
                                            Shapes.box(
                                                    1.0 - maxZ,
                                                    minY,
                                                    minX,
                                                    1.0 - minZ,
                                                    maxY,
                                                    maxX)));
            current = buffer[0];
        }
        return current;
    }
}
