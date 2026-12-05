package io.github.horonet.terminal;

import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlock;
import io.github.horonet.net.NetDeviceBlockEntity;
import net.minecraft.server.level.ServerPlayer;

/**
 * Network Terminal: right-click shows the storages it reaches, all in one window with real slots side by side.
 * Its own network settings open from the terminal window (and sneak + right-click shows its status).
 */
public class TerminalBlock extends NetDeviceBlock {
    public TerminalBlock(Properties properties) {
        super(properties, Kind.TERMINAL, TerminalBlockEntity::new);
    }

    @Override
    protected void use(ServerPlayer player, NetDeviceBlockEntity be) {
        ManagerMenu.open(player, be.getBlockPos());
    }
}
