package cn.pixelmc.doorstepguestbook.block;

import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.EnumMap;
import java.util.Map;

import javax.annotation.Nullable;

public final class WallGuestbookBlock extends AbstractGuestbookBlock {
    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);

    static {
        VoxelShape north =
                Shapes.or(
                        Block.box(1.0, 2.0, 14.5, 15.0, 15.0, 16.0),
                        Block.box(1.25, 4.5, 5.5, 14.75, 10.5, 14.5));
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            SHAPES.put(dir, rotateShape(dir, north));
        }
    }

    public WallGuestbookBlock(GuestbookWood wood, Properties properties) {
        super(GuestbookStyle.WALL, wood, properties);
    }

    @Override
    protected VoxelShape shapeFor(Direction facing) {
        return SHAPES.getOrDefault(facing, SHAPES.get(Direction.NORTH));
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        LevelReader level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction clicked = context.getClickedFace();
        if (clicked.getAxis().isHorizontal()) {
            BlockState candidate = defaultBlockState().setValue(FACING, clicked);
            if (candidate.canSurvive(level, pos)) {
                return candidate;
            }
        }
        for (Direction dir : context.getNearestLookingDirections()) {
            if (dir.getAxis().isHorizontal()) {
                BlockState candidate = defaultBlockState().setValue(FACING, dir.getOpposite());
                if (candidate.canSurvive(level, pos)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        Direction facing = state.getValue(FACING);
        BlockPos supportPos = pos.relative(facing.getOpposite());
        return level.getBlockState(supportPos).isFaceSturdy(level, supportPos, facing);
    }

    @Override
    public BlockState updateShape(
            BlockState state,
            Direction direction,
            BlockState neighborState,
            LevelAccessor level,
            BlockPos pos,
            BlockPos neighborPos) {
        if (direction.getOpposite() == state.getValue(FACING) && !state.canSurvive(level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, direction, neighborState, level, pos, neighborPos);
    }
}
