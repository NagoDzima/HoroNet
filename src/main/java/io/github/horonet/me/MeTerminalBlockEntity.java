package io.github.horonet.me;

import io.github.horonet.net.DeviceUi;
import io.github.horonet.net.Kind;
import io.github.horonet.net.Proto;
import io.github.horonet.net.engine.NetEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

/**
 * ME terminal and ME crafting terminal: right-click opens the storage list of the grid the terminal belongs to.
 * Usable by whoever may configure the terminal, or whom the controller admits (owner, allowed, public).
 */
public class MeTerminalBlockEntity extends MeDeviceBlockEntity implements MeUsable {
    public MeTerminalBlockEntity(BlockPos pos, BlockState state) {
        super(MeRegistry.TERMINAL_BE.get(), pos, state);
    }

    public boolean crafting() {
        return kind == Kind.ME_CRAFTING_TERMINAL;
    }

    public boolean mayUse(ServerPlayer player) {
        MeControllerBlockEntity c = controller();
        return canConfigure(player) || c != null && c.admits(player);
    }

    @Override
    public void use(ServerPlayer player) {
        if (owner() == null) {
            setOwner(player);
        }
        MeControllerBlockEntity c = controller();
        if (!online() || c == null) {
            player.displayClientMessage(Component.translatable("horonet.me.offline",
                    MeText.reason(meReason(), meDetail())), true);
            if (canConfigure(player)) {
                DeviceUi.open(player, this); // an offline terminal opens its settings instead
            }
            return;
        }
        if (!mayUse(player)) {
            player.displayClientMessage(Component.translatable("horonet.me.denied", c.ownerName()), true);
            return;
        }
        // opening is explicit traffic: it counts on the ACLs on the way
        if (level instanceof ServerLevel sl && !NetEngine.of(sl).reach(this, c, Proto.ME)) {
            player.displayClientMessage(Component.translatable("horonet.me.offline",
                    Component.translatable("horonet.net.unreachable.host_down")), true);
            return;
        }
        MeTerminalMenu.open(player, MeTerminalMenu.blockAccess(this), crafting(), Component.literal(hostname()));
    }
}
