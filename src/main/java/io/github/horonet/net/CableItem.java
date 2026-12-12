package io.github.horonet.net;

import java.util.EnumSet;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;

/**
 * The cable item. Sneak-using it on a cable (or placing it into a block that already holds one) adds a strand;
 * a plain click places the next cable as usual.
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
            if (player.isSecondaryUseActive() && level.getBlockState(ctx.getClickedPos()).is(getBlock())) {
                return addStrand(ctx, player, ctx.getClickedPos());
            }
            BlockPos target = new BlockPlaceContext(ctx).getClickedPos();
            if (level.getBlockState(target).is(getBlock())) {
                return addStrand(ctx, player, target);
            }
        }
        return super.useOn(ctx);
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
