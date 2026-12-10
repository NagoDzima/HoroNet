package io.github.horonet.me;

import net.minecraft.server.level.ServerPlayer;

/** An ME block with its own right-click behaviour (terminal list, drive slots, bus filter). */
public interface MeUsable {
    void use(ServerPlayer player);
}
