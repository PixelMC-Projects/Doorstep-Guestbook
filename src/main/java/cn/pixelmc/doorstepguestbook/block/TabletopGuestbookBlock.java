package cn.pixelmc.doorstepguestbook.block;

import cn.pixelmc.doorstepguestbook.model.GuestbookStyle;
import cn.pixelmc.doorstepguestbook.model.GuestbookWood;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.EnumMap;
import java.util.Map;

public final class TabletopGuestbookBlock extends AbstractGuestbookBlock {
    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);

    static {
        VoxelShape north =
                Shapes.or(
                        Block.box(1.0, 0.0, 2.0, 15.0, 1.5, 14.0),
                        Block.box(1.75, 1.5, 3.75, 10.75, 2.85, 12.25),
                        Block.box(11.25, 1.5, 4.25, 13.75, 5.0, 11.25));
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            SHAPES.put(dir, rotateShape(dir, north));
        }
    }

    public TabletopGuestbookBlock(GuestbookWood wood, Properties properties) {
        super(GuestbookStyle.TABLETOP, wood, properties);
    }

    @Override
    protected VoxelShape shapeFor(Direction facing) {
        return SHAPES.getOrDefault(facing, SHAPES.get(Direction.NORTH));
    }
}
