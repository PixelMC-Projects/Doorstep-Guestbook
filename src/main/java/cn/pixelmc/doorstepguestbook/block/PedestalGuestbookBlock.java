package cn.pixelmc.doorstepguestbook.block;

import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.EnumMap;
import java.util.Map;

public final class PedestalGuestbookBlock extends AbstractGuestbookBlock {
    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);

    static {
        VoxelShape north =
                Shapes.or(
                        Block.box(2.0, 0.0, 2.0, 14.0, 2.5, 14.0),
                        Block.box(5.0, 2.5, 5.0, 11.0, 10.5, 11.0),
                        Block.box(1.0, 10.5, 2.5, 15.0, 15.5, 13.5));
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            SHAPES.put(dir, rotateShape(dir, north));
        }
    }

    public PedestalGuestbookBlock(GuestbookWood wood, Properties properties) {
        super(GuestbookStyle.PEDESTAL, wood, properties);
    }

    @Override
    protected VoxelShape shapeFor(Direction facing) {
        return SHAPES.getOrDefault(facing, SHAPES.get(Direction.NORTH));
    }
}
