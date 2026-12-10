package io.github.horonet.net.cli;

import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Extension point of the command line for other packages (the ME storage system): extra command paths for the
 * small command sets ({@code H#} devices) and for the PC / tablet Command Prompt, without editing the shells.
 *
 * <p>Specs use the {@link Cmd} syntax ("me storage add TARGET", "speed &lt;1-64&gt;", {@code #help_text}).
 * Register at mod construction, before the first command runs (trees are built lazily once per kind).
 */
public final class CliExtensions {
    /** A command handler: gets the parsed call. */
    @FunctionalInterface
    public interface Handler {
        void run(Call call);
    }

    private record Entry(Predicate<Kind> kinds, String spec, Handler handler) {
    }

    private static final List<Entry> SMALL = new ArrayList<>();
    private static final Cmd PC = Cmd.root();
    private static boolean pcAny;

    private CliExtensions() {}

    /** Adds a command to the small command set of every kind matching {@code kinds}. */
    public static synchronized void register(Predicate<Kind> kinds, String spec, Handler handler) {
        SMALL.add(new Entry(kinds, spec, handler));
    }

    /** Adds a command to the PC / tablet Command Prompt. */
    public static synchronized void registerPc(String spec, Handler handler) {
        PC.add(spec, (c, a) -> handler.run(new Call(c, a)));
        pcAny = true;
    }

    /** Called by {@link SmallShell} when it builds the tree of a kind. */
    static synchronized void addTo(Kind kind, Cmd tree) {
        for (Entry e : SMALL) {
            if (e.kinds.test(kind)) {
                Handler h = e.handler;
                tree.add(e.spec, (c, a) -> h.run(new Call(c, a)));
            }
        }
    }

    /** PC / tablet: runs the line if it is an extension command; false = not ours (first word unknown). */
    static boolean runPc(Ctx c, String line, int promptLen) {
        if (!pcAny) {
            return false;
        }
        if (line.endsWith("?")) {
            List<String> help = Cmd.help(PC, line.substring(0, line.length() - 1), promptLen);
            Cmd.Result probe = Cmd.parse(PC, line.substring(0, line.length() - 1), promptLen, false);
            if (probe.firstWord && !line.strip().equals("?")) {
                return false;
            }
            c.p(help);
            return true;
        }
        Cmd.Result r = Cmd.parse(PC, line, promptLen, true);
        if (r.ok()) {
            r.node.run.run(c, new Cmd.Args(r.words, r.restPos));
            return true;
        }
        if (r.firstWord) {
            return false;
        }
        c.p(r.error);
        return true;
    }

    /** One parsed command line, as seen by an extension. */
    public static final class Call {
        private final Ctx c;
        private final Cmd.Args a;

        Call(Ctx c, Cmd.Args a) {
            this.c = c;
            this.a = a;
        }

        public ServerPlayer player() {
            return c.player;
        }

        public NetHost host() {
            return c.host;
        }

        /** The block entity of the device, or null for a tablet. */
        @Nullable
        public NetDeviceBlockEntity be() {
            return c.be();
        }

        public ServerLevel level() {
            return c.level();
        }

        /** Words of the line (keywords expanded to their full form). */
        public List<String> words() {
            return a.w;
        }

        public String arg(int i) {
            return a.get(i);
        }

        public int num(int i) {
            return a.num(i);
        }

        /** The word after a keyword ("" if none). */
        public String after(String keyword) {
            return a.after(keyword);
        }

        /** Raw text from the REST placeholder on (LINE), or "". */
        public String rest(String line) {
            return a.restPos >= 0 && a.restPos <= line.length() ? line.substring(a.restPos) : "";
        }

        public void print(String line) {
            c.p(line);
        }

        public void print(List<String> lines) {
            c.p(lines);
        }

        /** Config changed: save and mark the network dirty. */
        public void changed() {
            c.changed();
        }

        /** Adds an event log line on the device. */
        public void log(String text) {
            c.log(text);
        }

        /** "console by NAME" or "vty0 (IP)". */
        public String origin() {
            return c.origin();
        }

        /** Is this a remote (ssh / telnet) session? */
        public boolean remote() {
            return c.shell.remote();
        }
    }
}
