package io.github.horonet.net.wire;

import io.github.horonet.net.CableBlock;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/**
 * A free wire of one colour (one item per dye colour). Ports are handled by the device / cabinet blocks (they see the
 * click first); this item handles the rest: sneak + click on any surface adds a waypoint, sneak + click in the air
 * cancels the wire in progress.
 */
public class WireItem extends Item {
    private final DyeColor color;

    public WireItem(Properties properties, DyeColor color) {
        super(properties);
        this.color = color;
    }

    public DyeColor color() {
        return color;
    }

    @Override
    public Component getName(ItemStack stack) {
        return Component.translatable("item.horonet.wire", CableBlock.colorName(color));
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Player player = ctx.getPlayer();
        if (player instanceof ServerPlayer sp && ctx.getLevel() instanceof ServerLevel level) {
            if (player.isSecondaryUseActive()) {
                Wires.waypoint(sp, level, ctx.getClickLocation(), ctx.getClickedFace(), color);
            } else {
                sp.displayClientMessage(Component.translatable("horonet.wire.hint"), true);
            }
        }
        return InteractionResult.sidedSuccess(ctx.getLevel().isClientSide);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (player.isSecondaryUseActive() && player instanceof ServerPlayer sp && Wires.cancel(sp)) {
            return InteractionResultHolder.success(player.getItemInHand(hand));
        }
        return super.use(level, player, hand);
    }
}
