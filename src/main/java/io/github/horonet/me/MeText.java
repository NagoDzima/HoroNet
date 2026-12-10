package io.github.horonet.me;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Player-facing texts shared by ME classes. */
public final class MeText {
    private MeText() {}

    /** A reason key (ME, trace or Wi-Fi) with its detail: "access denied by ACL (R1)". */
    public static MutableComponent reason(String key, String detail) {
        MutableComponent c = Component.translatable(key == null || key.isEmpty() ? MeWorld.NO_SERVER : key);
        return detail == null || detail.isEmpty() ? c : c.append(" (" + detail + ")");
    }
}
