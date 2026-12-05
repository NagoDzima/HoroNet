package io.github.horonet.net.config;

import net.minecraft.nbt.CompoundTag;

/**
 * Radio settings of an access point or a Wi-Fi repeater. A repeater joins the network named {@link #ssid} with
 * {@link #psk} (like a client) and rebroadcasts the same SSID / key on its own channel.
 */
public final class WifiConfig {
    public String ssid = "";
    public boolean wpa2;
    public String psk = "";
    /** 1, 6 or 11. */
    public int channel = 1;
    public boolean radio = true;

    public static boolean validChannel(int c) {
        return c == 1 || c == 6 || c == 11;
    }

    /** Does a client key match this radio's security? */
    public boolean keyMatches(String key) {
        return !wpa2 || psk.equals(key);
    }

    public WifiConfig validate() {
        ssid = Text.clean(ssid, Text.MAX_SSID);
        psk = Text.clean(psk, Text.MAX_PSK);
        if (!validChannel(channel)) {
            channel = 1;
        }
        if (wpa2 && !Text.validPsk(psk)) {
            wpa2 = false;
            psk = "";
        }
        return this;
    }

    public CompoundTag save(boolean withSecrets) {
        CompoundTag t = new CompoundTag();
        t.putString("ssid", ssid);
        t.putBoolean("wpa2", wpa2);
        if (withSecrets) {
            t.putString("psk", psk);
        }
        t.putInt("channel", channel);
        t.putBoolean("radio", radio);
        return t;
    }

    public static WifiConfig load(CompoundTag t) {
        WifiConfig c = new WifiConfig();
        c.ssid = t.getString("ssid");
        c.wpa2 = t.getBoolean("wpa2");
        c.psk = t.getString("psk");
        c.channel = t.contains("channel") ? t.getInt("channel") : 1;
        c.radio = !t.contains("radio") || t.getBoolean("radio");
        return c.validate();
    }
}
