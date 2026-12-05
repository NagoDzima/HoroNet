package io.github.horonet.client;

import net.minecraft.client.Minecraft;

/** Opens (or refreshes) the Scenario Controller screen when the server sends its data. */
public final class ClientNet {
    private ClientNet() {}

    public static void openScenario(io.github.horonet.network.ScenarioPayloads.Sync payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ScenarioScreen open && open.pos().equals(payload.pos())) {
            open.update(payload);
            return;
        }
        mc.setScreen(new ScenarioScreen(payload));
    }
}
