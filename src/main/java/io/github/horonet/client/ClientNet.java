package io.github.horonet.client;

import io.github.horonet.network.RouterSyncPayload;
import net.minecraft.client.Minecraft;

/** Opens (or refreshes) the router settings screen when the server sends its data. */
public final class ClientNet {
    private ClientNet() {}

    public static void openService(io.github.horonet.network.ServiceSyncPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (payload.kind() == io.github.horonet.network.ServiceSyncPayload.REPEATER) {
            if (mc.screen instanceof RepeaterScreen open && open.pos().equals(payload.pos())) {
                open.update(payload);
            } else {
                mc.setScreen(new RepeaterScreen(payload));
            }
            return;
        }
        if (mc.screen instanceof ServiceScreen open && open.pos().equals(payload.pos())) {
            open.update(payload);
            return;
        }
        mc.setScreen(new ServiceScreen(payload));
    }

    public static void openScenario(io.github.horonet.network.ScenarioPayloads.Sync payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ScenarioScreen open && open.pos().equals(payload.pos())) {
            open.update(payload);
            return;
        }
        mc.setScreen(new ScenarioScreen(payload));
    }

    public static void openRouter(RouterSyncPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof IpConfigScreen dialog && dialog.parent().router().equals(payload.router())) {
            dialog.parent().update(payload); // the dialog stays; its router screen gets the fresh data
            return;
        }
        if (mc.screen instanceof RouterScreen open && open.router().equals(payload.router())) {
            open.update(payload);
            return;
        }
        // opened from a terminal: go back to it when the settings close
        mc.setScreen(new RouterScreen(payload, mc.screen instanceof ManagerScreen ms ? ms : null));
    }
}
