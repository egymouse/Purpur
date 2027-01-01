package org.purpurmc.purpur.util;

import java.util.function.IntUnaryOperator;
import java.util.function.UnaryOperator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Maps barrier block states to red stained glass for packets sent to clients.
 * The real block state on the server is never changed.
 */
public final class BarrierVisualization {
    private static final BlockState REPLACEMENT_STATE = Blocks.STAINED_GLASS.red().defaultBlockState();
    private static final int REPLACEMENT_STATE_ID = Block.getId(REPLACEMENT_STATE);
    private static final int[] BARRIER_STATE_IDS = Blocks.BARRIER.getStateDefinition().getPossibleStates()
        .stream()
        .mapToInt(Block::getId)
        .toArray();
    private static final IntUnaryOperator STATE_ID_MAPPER = BarrierVisualization::mapStateId;
    private static final UnaryOperator<BlockState> STATE_MAPPER = BarrierVisualization::mapState;

    private BarrierVisualization() {
    }

    public static boolean isEnabled(final Level level) {
        return level.purpurConfig.barrierVisualization;
    }

    public static BlockState replacementState() {
        return REPLACEMENT_STATE;
    }

    public static BlockState mapState(final BlockState state) {
        return state.is(Blocks.BARRIER) ? REPLACEMENT_STATE : state;
    }

    public static int mapStateId(final int stateId) {
        for (final int barrierStateId : BARRIER_STATE_IDS) {
            if (stateId == barrierStateId) {
                return REPLACEMENT_STATE_ID;
            }
        }
        return stateId;
    }

    public static IntUnaryOperator stateIdMapper() {
        return STATE_ID_MAPPER;
    }

    public static UnaryOperator<BlockState> stateMapper() {
        return STATE_MAPPER;
    }
}
