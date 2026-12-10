package io.github.horonet.me;

import javax.annotation.Nullable;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * One kind of item in ME storage: exact item + data components (count ignored). Immutable: the wrapped stack is a
 * private copy with count 1 and is never handed out (use {@link #stack(int)}).
 */
public final class MeKey {
    private final ItemStack stack;
    private final int hash;

    private MeKey(ItemStack stack) {
        this.stack = stack;
        this.hash = ItemStack.hashItemAndComponents(stack);
    }

    /** The key of a stack, or null for an empty stack. */
    @Nullable
    public static MeKey of(ItemStack stack) {
        return stack == null || stack.isEmpty() ? null : new MeKey(stack.copyWithCount(1));
    }

    public Item item() {
        return stack.getItem();
    }

    /** A fresh stack of this item with the given count (may exceed the max stack size: callers split). */
    public ItemStack stack(int count) {
        return stack.copyWithCount(count);
    }

    /** Read-only view for rendering / comparisons. Never modify it. */
    public ItemStack view() {
        return stack;
    }

    public int maxStackSize() {
        return Math.max(1, stack.getMaxStackSize());
    }

    public boolean matches(ItemStack other) {
        return !other.isEmpty() && ItemStack.isSameItemSameComponents(stack, other);
    }

    public String itemId() {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    public Tag save(HolderLookup.Provider registries) {
        return stack.save(registries);
    }

    @Nullable
    public static MeKey load(HolderLookup.Provider registries, @Nullable Tag tag) {
        if (tag == null) {
            return null;
        }
        return ItemStack.parse(registries, tag).map(MeKey::of).orElse(null);
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof MeKey k && k.hash == hash && ItemStack.isSameItemSameComponents(stack, k.stack);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        return itemId();
    }
}
