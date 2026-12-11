package io.github.horonet.net;

import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

/**
 * A device with a front (storage interface, block activator). FACING points at the block it works on, like a
 * hopper: placed against a chest, it faces that chest. The front face is never a network port.
 */
public class DirectionalDeviceBlock extends NetDeviceBlock {
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    public DirectionalDeviceBlock(Properties properties, Kind kind,
                                  BiFunction<BlockPos, BlockState, ? extends NetDeviceBlockEntity> factory) {
        super(properties, kind, factory);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder); // OPEN for the drive
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(FACING, ctx.getClickedFace().getOpposite());
    }

    @Override
    public boolean isPort(BlockState state, Direction face) {
        return !state.hasProperty(FACING) || state.getValue(FACING) != face;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }
}
