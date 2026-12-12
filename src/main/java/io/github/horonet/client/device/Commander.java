package io.github.horonet.client.device;

import io.github.horonet.network.CliOutputPayload;
import io.github.horonet.network.DeviceCommandPayload;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Sends command lines for one device, one at a time: the next line goes out only after the reply to the previous
 * one arrived (or timed out) and at least {@link #GAP} ticks later, so a multi-field form never hits the server's
 * 20 lines / s flood guard. For IOS-like devices (router, switch) a job also walks the CLI to the right mode first
 * ({@code enable}, {@code configure terminal}, {@code exit}) using the prompt of the last reply, and ends with
 * {@code end}. GUI jobs and console lines share the queue, so the console always shows what the GUI did.
 */
final class Commander {
    enum Mode {
        /** IOS: global config mode, {@code end} afterwards. Other devices: as FLAT. */
        CONFIG,
        /** IOS: privileged exec mode. Other devices: as FLAT. */
        EXEC,
        /** Small command sets: leave a sub-mode ({@code (dhcp-config)#}) first. */
        FLAT,
        /** Typed in the console: sent as is. */
        RAW
    }

    interface Listener {
        /** A line was sent (for the console echo). */
        void sent(String prompt, String line, boolean gui);

        /** The reply to a line (lines may be empty). */
        void output(@Nullable String line, boolean gui, CliOutputPayload payload);

        /** A GUI job could not run (lang key under horonet.dev.). */
        void aborted(String key);
    }

    private record Job(Mode mode, List<String> lines, boolean gui) {
    }

    static final int GAP = 2;
    private static final int TIMEOUT = 60;
    private static final int MAX_NAV = 6;

    private final BlockPos pos;
    private final int slot;
    private final boolean ios;
    private final Listener listener;
    private final Deque<Job> jobs = new ArrayDeque<>();
    /** Prompt of the last reply ("" = unknown). */
    String prompt = "";
    @Nullable
    private Job job;
    private int body;
    private int nav;
    private boolean tail;
    @Nullable
    private String outstanding;
    private boolean outstandingGui;
    private int wait;
    private int cooldown;

    Commander(BlockPos pos, int slot, boolean ios, Listener listener) {
        this.pos = pos;
        this.slot = slot;
        this.ios = ios;
        this.listener = listener;
    }

    void submit(Mode mode, List<String> lines, boolean gui) {
        if (!lines.isEmpty()) {
            jobs.add(new Job(mode, List.copyOf(lines), gui));
        }
    }

    boolean busy() {
        return job != null || !jobs.isEmpty() || outstanding != null;
    }

    int pendingJobs() {
        return jobs.size() + (job != null ? 1 : 0);
    }

    void clear() {
        jobs.clear();
        job = null;
    }

    void tick() {
        if (outstanding != null) {
            if (++wait < TIMEOUT) {
                return;
            }
            outstanding = null; // no answer (flood guard / lost): go on
        }
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        while (true) {
            if (job == null) {
                job = jobs.poll();
                if (job == null) {
                    return;
                }
                body = 0;
                nav = 0;
                tail = false;
            }
            String line = next(job);
            if (line == null) {
                job = null;
                continue;
            }
            send(line, job.gui);
            return;
        }
    }

    /** The next line of the job, or null when it is finished (or aborted). */
    @Nullable
    private String next(Job j) {
        if (body == 0 && j.mode != Mode.RAW) {
            String step = navigate(j.mode);
            if (step == ABORT) {
                abort("err.enable_password");
                return null;
            }
            if (step != null) {
                if (++nav > MAX_NAV) {
                    abort("err.mode");
                    return null;
                }
                return step;
            }
        }
        if (body < j.lines.size()) {
            return j.lines.get(body++);
        }
        if (ios && j.mode == Mode.CONFIG && !tail) {
            tail = true;
            return "end";
        }
        return null;
    }

    private static final String ABORT = "\u0000abort";

    /** One step towards the job's mode, null when already there. */
    @Nullable
    private String navigate(Mode mode) {
        String p = prompt.strip();
        if (p.endsWith(":")) {
            return ABORT; // a password is being asked (enable secret): the user has to type it in the console
        }
        if (!ios || mode == Mode.FLAT) {
            return p.contains("(dhcp-config)") || p.contains("(config") ? "exit" : null;
        }
        if (p.isEmpty()) {
            return ""; // ask for the prompt first
        }
        if (p.endsWith(">")) {
            return "enable";
        }
        if (p.endsWith(")#")) {
            if (mode == Mode.EXEC) {
                return "end";
            }
            return p.endsWith("(config)#") ? null : "exit";
        }
        if (p.endsWith("#")) {
            return mode == Mode.CONFIG ? "configure terminal" : null;
        }
        return null;
    }

    private void abort(String key) {
        jobs.removeIf(Job::gui);
        job = null;
        listener.aborted(key);
    }

    private void send(String line, boolean gui) {
        outstanding = line;
        outstandingGui = gui;
        wait = 0;
        cooldown = GAP;
        listener.sent(prompt, line, gui);
        PacketDistributor.sendToServer(new DeviceCommandPayload(pos, slot, false, line));
    }

    /** A reply for this device arrived. */
    void onOutput(CliOutputPayload p) {
        String line = outstanding;
        boolean gui = outstandingGui;
        outstanding = null;
        prompt = p.prompt();
        listener.output(line, gui, p);
    }
}
