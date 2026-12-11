package io.github.horonet.scenario;

import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlock;
import io.github.horonet.net.NetDeviceBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/**
 * The Scenario Controller: a smart-home hub and a network host. Right-click opens its rules; it gives a redstone
 * signal on its sides while POWERED.
 */
public class ScenarioBlock extends NetDeviceBlock {
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;

    public ScenarioBlock(Properties properties) {
        super(properties, Kind.SCENARIO, ScenarioBlockEntity::new);
        registerDefaultState(defaultBlockState().setValue(POWERED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder); // facing
        builder.add(POWERED);
    }

    @Override
    protected void use(ServerPlayer player, NetDeviceBlockEntity be) {
        if (be instanceof ScenarioBlockEntity sbe) {
            if (sbe.owner() == null) {
                sbe.setOwner(player);
            }
            ScenarioActions.open(player, sbe);
        }
    }

    @Override
    protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return state.getValue(POWERED) ? 15 : 0;
    }
}
