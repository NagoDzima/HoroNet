package io.github.horonet.me.craft;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * An encoded pattern (made from a blank pattern in the crafting terminal's pattern mode). Sneak + use in the air
 * wipes it back to a blank pattern (also possible with the terminal's "clear" button).
 */
public class PatternItem extends Item {
    public PatternItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!player.isShiftKeyDown()) {
            return InteractionResultHolder.pass(stack);
        }
        if (!level.isClientSide) {
            player.setItemInHand(hand, new ItemStack(CraftRegistry.BLANK_PATTERN.get(), stack.getCount()));
            player.displayClientMessage(Component.translatable("horonet.me.pattern.cleared"), true);
        }
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        PatternData d = PatternData.of(stack);
        if (d == null) {
            tooltip.add(Component.translatable("horonet.me.pattern.empty").withStyle(ChatFormatting.GRAY));
            return;
        }
        tooltip.add(Component.translatable(d.processing() ? "horonet.me.pattern.processing" : "horonet.me.pattern.crafting")
                .withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.translatable("horonet.me.pattern.makes").withStyle(ChatFormatting.GRAY));
        for (ItemStack s : d.outputs()) {
            if (!s.isEmpty()) {
                tooltip.add(Component.literal("  " + s.getCount() + " × ").append(s.getHoverName()).withStyle(ChatFormatting.WHITE));
            }
        }
        tooltip.add(Component.translatable("horonet.me.pattern.from").withStyle(ChatFormatting.GRAY));
        for (var e : d.inputTotals().entrySet()) {
            tooltip.add(Component.literal("  " + e.getValue() + " × ").append(e.getKey().view().getHoverName())
                    .withStyle(ChatFormatting.WHITE));
        }
        if (!d.processing()) {
            tooltip.add(Component.translatable(d.substitutes() ? "horonet.me.pattern.subst_on" : "horonet.me.pattern.subst_off")
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        tooltip.add(Component.translatable("horonet.me.pattern.clear_hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
