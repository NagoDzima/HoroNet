package io.github.horonet.net;

import io.github.horonet.HoroNet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Front lids of servers / racks ({@link BlockStateProperties#OPEN}): the lid is open while at least one player has
 * that device's window open. Opening a device UI adds the player as a viewer; the client says when its window closed
 * ({@code DeviceClosePayload}, or a menu's {@code removed}). Every second viewers who left, changed dimension or walked
 * more than {@link #RANGE} blocks away are dropped, so a lid never stays open by mistake.
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class Lids {
    public static final double RANGE = 8.0;
    private static final Map<GlobalPos, Set<UUID>> VIEWERS = new HashMap<>();

    private Lids() {}

    /** A player opened the window of the device at pos (no-op for blocks without a lid or far away). */
    public static void open(ServerPlayer player, BlockPos pos) {
        Level level = player.level();
        BlockState s = level.getBlockState(pos);
        if (!s.hasProperty(BlockStateProperties.OPEN) || !near(player, pos)) {
            return;
        }
        VIEWERS.computeIfAbsent(GlobalPos.of(level.dimension(), pos.immutable()), k -> new HashSet<>()).add(player.getUUID());
        set(level, pos, true);
    }

    /** The player's window of the device at pos was closed. */
    public static void close(ServerPlayer player, BlockPos pos) {
        GlobalPos key = GlobalPos.of(player.level().dimension(), pos.immutable());
        Set<UUID> v = VIEWERS.get(key);
        if (v == null) {
            return;
        }
        v.remove(player.getUUID());
        if (v.isEmpty()) {
            VIEWERS.remove(key);
            set(player.level(), pos, false);
        }
    }

    /** The block was removed. */
    public static void forget(Level level, BlockPos pos) {
        VIEWERS.remove(GlobalPos.of(level.dimension(), pos));
    }

    private static boolean near(ServerPlayer p, BlockPos pos) {
        return p.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= RANGE * RANGE;
    }

    private static void set(Level level, BlockPos pos, boolean open) {
        if (!level.isLoaded(pos)) {
            return;
        }
        BlockState s = level.getBlockState(pos);
        if (!s.hasProperty(BlockStateProperties.OPEN) || s.getValue(BlockStateProperties.OPEN) == open) {
            return;
        }
        level.setBlock(pos, s.setValue(BlockStateProperties.OPEN, open), 3);
        level.playSound(null, pos, open ? SoundEvents.IRON_TRAPDOOR_OPEN : SoundEvents.IRON_TRAPDOOR_CLOSE,
                SoundSource.BLOCKS, 0.4f, 1.3f);
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (VIEWERS.isEmpty() || server.getTickCount() % 20 != 0) {
            return;
        }
        Iterator<Map.Entry<GlobalPos, Set<UUID>>> it = VIEWERS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<GlobalPos, Set<UUID>> e = it.next();
            GlobalPos gp = e.getKey();
            e.getValue().removeIf(id -> {
                ServerPlayer p = server.getPlayerList().getPlayer(id);
                return p == null || p.isRemoved() || p.level().dimension() != gp.dimension() || !near(p, gp.pos());
            });
            if (e.getValue().isEmpty()) {
                it.remove();
                ServerLevel level = server.getLevel(gp.dimension());
                if (level != null) {
                    set(level, gp.pos(), false);
                }
            }
        }
    }

    /** Close every lid before the world is saved for the last time. */
    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent event) {
        for (GlobalPos gp : VIEWERS.keySet()) {
            ServerLevel level = event.getServer().getLevel(gp.dimension());
            if (level != null) {
                set(level, gp.pos(), false);
            }
        }
        VIEWERS.clear();
    }
}
