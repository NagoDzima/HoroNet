package io.github.horonet.me;

import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

/**
 * Extension points for autocrafting (work package ME-2). ME-1 ships a provider that knows no recipes; ME-2 installs
 * its own with {@link #setCrafting(Crafting)} at mod construction. Server thread only.
 */
public final class MeHooks {
    /** What autocrafting offers to storage (all methods are called on the server thread). */
    public interface Crafting {
        /** Keys this grid can craft (shown in terminals as craftable entries, also with count 0). */
        default Set<MeKey> craftables(MeGrid grid) {
            return Set.of();
        }

        /** Bumped whenever {@link #craftables} changes (terminals resend the craftable flags). */
        default long craftablesVersion(MeGrid grid) {
            return 0;
        }

        /**
         * A player middle-clicked a craftable entry in a terminal: open the craft dialog. Return false when
         * the key is not craftable (the terminal then does nothing).
         */
        default boolean openCraftDialog(ServerPlayer player, MeTerminalMenu menu, MeKey key) {
            return false;
        }

        /**
         * An export bus with "craft if missing" found nothing of {@code key} in stock. Start (or keep) a job for
         * {@code amount}; return true when a job runs or was started. Called at most once per bus operation.
         */
        default boolean requestCraft(MeGrid grid, MeKey key, long amount, BlockPos requester) {
            return false;
        }
    }

    private static Crafting crafting = new Crafting() {
    };

    private MeHooks() {}

    public static void setCrafting(Crafting c) {
        crafting = c;
    }

    public static Crafting crafting() {
        return crafting;
    }

    /** Is the key craftable in this grid? */
    public static boolean craftable(@Nullable MeGrid grid, MeKey key) {
        return grid != null && crafting.craftables(grid).contains(key);
    }
}
