package io.github.horonet.net;

import java.util.EnumSet;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The cable item. Sneak-using it on a cable adds a strand (once per click, not on every repeat of a held button); a
 * plain click places the next cable (and, with a first port chosen, joins that cable's loose end: see
 * {@link CableRouting}). Using it on a device port starts or finishes an automatic route; sneak-using it on nothing
 * cancels one.
 */
public class CableItem extends BlockItem {
    public CableItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        Player player = ctx.getPlayer();
        if (player != null) {
            BlockPos clicked = ctx.getClickedPos();
            boolean onCable = level.getBlockState(clicked).is(getBlock());
            if (onCable && !player.isSecondaryUseActive() && player instanceof ServerPlayer sp
                    && level instanceof ServerLevel server && CableRouting.pending(sp, server)) {
                if (CableRouting.clickCable(sp, server, clicked, new BlockHitResult(ctx.getClickLocation(),
                        ctx.getClickedFace(), clicked, ctx.isInside()))) {
                    return InteractionResult.SUCCESS;
                }
            }
            if (player.isSecondaryUseActive() && onCable) {
                return addStrand(ctx, player, clicked);
            }
            // a cable is already where this would go (e.g. the held button repeated): never add a strand silently
            BlockPos target = new BlockPlaceContext(ctx).getClickedPos();
            if (level.getBlockState(target).is(getBlock())) {
                return InteractionResult.FAIL;
            }
        }
        return super.useOn(ctx);
    }

    /** Sneak + click on nothing: forget the first port of a route. */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (player.isSecondaryUseActive() && player instanceof ServerPlayer sp && CableRouting.cancel(sp)) {
            return InteractionResultHolder.success(player.getItemInHand(hand));
        }
        return super.use(level, player, hand);
    }

    private InteractionResult addStrand(UseOnContext ctx, Player player, BlockPos pos) {
        Level level = ctx.getLevel();
        if (!player.mayUseItemAt(pos, ctx.getClickedFace(), ctx.getItemInHand()) || !level.mayInteract(player, pos)) {
            return InteractionResult.FAIL;
        }
        Map<DyeColor, Integer> present = CableBlock.strands(level, pos);
        if (present.size() >= DyeColor.values().length) {
            player.displayClientMessage(Component.translatable("horonet.cable.full"), true);
            return InteractionResult.FAIL;
        }
        if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof CableBlockEntity be) {
            if (!(player instanceof ServerPlayer sp) || !CableRouting.allowStrand(sp, pos, level.getGameTime())) {
                return InteractionResult.FAIL;
            }
            DyeColor color = freeColor(server, pos, present);
            be.addStrand(server, color);
            SoundType sound = getBlock().defaultBlockState().getSoundType();
            level.playSound(null, pos, sound.getPlaceSound(), SoundSource.BLOCKS, (sound.getVolume() + 1) / 2,
                    sound.getPitch() * 0.8f);
            player.displayClientMessage(Component.translatable("horonet.cable.added", CableBlock.colorName(color)), true);
            ctx.getItemInHand().consume(1, player);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** A colour the neighbouring cables already run (so bundles continue), else the first free one, gray first. */
    private static DyeColor freeColor(Level level, BlockPos pos, Map<DyeColor, Integer> present) {
        EnumSet<DyeColor> around = EnumSet.noneOf(DyeColor.class);
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            if (level.isLoaded(n)) {
                around.addAll(CableBlock.strands(level, n).keySet());
            }
        }
        around.removeAll(present.keySet());
        if (!around.isEmpty()) {
            return around.iterator().next();
        }
        if (!present.containsKey(DyeColor.GRAY)) {
            return DyeColor.GRAY;
        }
        for (DyeColor c : DyeColor.values()) {
            if (!present.containsKey(c)) {
                return c;
            }
        }
        return DyeColor.GRAY;
    }
}
