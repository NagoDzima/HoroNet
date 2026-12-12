package io.github.horonet.net;

/** Client-only animation state of a front lid (see client/DoorRenderer): progress 0..1, -1 = not started. */
public final class DoorAnim {
    public float progress = -1f;
    public float clock;
}
