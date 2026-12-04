package io.github.horonet.lan;

import com.mojang.serialization.MapCodec;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import io.github.horonet.terminal.HoroRegistry;

/**
 * The network blocks: router, repeater, DHCP server, DNS server. A right-click shows what the block does for
 * its network (the router opens its settings); sneak + right-click with an empty hand shows the whole network.
 */
public class NetBlock extends Block implements EntityBlock {
    public final NetIndex.Kind kind;

    public NetBlock(Properties properties, NetIndex.Kind kind) {
        super(properties);
        this.kind = kind;
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return simpleCodec(p -> new NetBlock(p, kind));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return kind == NetIndex.Kind.ROUTER ? new RouterBlockEntity(pos, state) : new NetNodeBlockEntity(pos, state);
    }

    @Nullable
    @Override
    @SuppressWarnings("unchecked")
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide || kind != NetIndex.Kind.ROUTER || type != HoroRegistry.ROUTER_BE.get()) {
            return null;
        }
        return (BlockEntityTicker<T>) (BlockEntityTicker<RouterBlockEntity>) RouterBlockEntity::serverTick;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide && placer instanceof Player p && level.getBlockEntity(pos) instanceof RouterBlockEntity r) {
            r.setOwner(p);
            r.scan();
        } else if (!level.isClientSide && placer instanceof Player p && level.getBlockEntity(pos) instanceof NetNodeBlockEntity n) {
            n.owner = p.getUUID();
            n.setChanged();
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer sp)) {
            return InteractionResult.CONSUME;
        }
        RouterBlockEntity router = level.getBlockEntity(pos) instanceof RouterBlockEntity r ? r : NetIndex.covering(level, pos);
        if (player.isShiftKeyDown()) {
            if (router == null) {
                sp.displayClientMessage(Component.translatable("horonet.net.no_network"), true);
            } else {
                NetView.toggle(sp, router);
            }
            return InteractionResult.CONSUME;
        }
        if (kind == NetIndex.Kind.ROUTER) {
            NetActions.openSettings(sp, (RouterBlockEntity) level.getBlockEntity(pos));
        } else if (level.getBlockEntity(pos) instanceof NetNodeBlockEntity node) {
            NetServices.open(sp, node, router); // repeaters open even outside a network (to connect them)
        }
        return InteractionResult.CONSUME;
    }

    /** Small signs of life: now and then a coloured spark rises from the antennas / the case. */
    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, net.minecraft.util.RandomSource r) {
        if (r.nextInt(kind == NetIndex.Kind.ROUTER ? 5 : 9) != 0) {
            return;
        }
        float[] c = switch (kind) {
            case ROUTER -> new float[] {0.35f, 0.85f, 1f};
            case REPEATER -> new float[] {0.8f, 0.55f, 1f};
            case DHCP -> new float[] {0.4f, 1f, 0.45f};
            case DNS -> new float[] {0.45f, 0.7f, 1f};
        };
        double x;
        double z;
        if (kind == NetIndex.Kind.ROUTER) { // one of the two antennas
            x = pos.getX() + (r.nextBoolean() ? 0.25 : 0.75);
            z = pos.getZ() + 0.25;
        } else {
            x = pos.getX() + 0.2 + r.nextDouble() * 0.6;
            z = pos.getZ() + 0.2 + r.nextDouble() * 0.6;
        }
        level.addParticle(new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(c[0], c[1], c[2]), 0.55f),
                x, pos.getY() + 1.02, z, 0, 0.02, 0);
        if (kind == NetIndex.Kind.ROUTER && r.nextInt(4) == 0) {
            level.addParticle(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK, x, pos.getY() + 1.1, z,
                    0, 0.04, 0);
        }
    }

    private static int countAddressed(RouterBlockEntity r) {
        int n = 0;
        for (RouterBlockEntity.Device d : r.devices()) {
            if (d.ip > 0) {
                n++;
            }
        }
        return n;
    }
}
