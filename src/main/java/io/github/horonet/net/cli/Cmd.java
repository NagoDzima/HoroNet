package io.github.horonet.net.cli;

import io.github.horonet.net.Ip;
import io.github.horonet.net.config.Text;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import javax.annotation.Nullable;

/**
 * A command tree node and the IOS-style parser over it: keywords match any unique prefix (case-insensitive),
 * placeholders validate their token, {@code ?} lists what may follow, errors point at the offending token.
 *
 * <p>Trees are built from specs like {@code "ip route A.B.C.D A.B.C.D A.B.C.D#Forwarding_router's_address"}:
 * lower-case words are keywords, upper-case words / {@code <a-b>} are placeholders, {@code #text} (underscores =
 * spaces) overrides the help text of that node.
 */
final class Cmd {
    enum Type { KW, IP, INT, WORD, IFACE, REST }

    @FunctionalInterface
    interface Handler {
        void run(Ctx c, Args a);
    }

    /** Validators of WORD-like placeholders. */
    private static final Map<String, Predicate<String>> WORDS = new HashMap<>();
    private static final Map<String, String> ARG_HELP = new HashMap<>();
    private static final Map<String, String> KW_HELP = new HashMap<>();

    static {
        WORDS.put("WORD", s -> !s.isEmpty());
        WORDS.put("HOSTNAME", s -> Text.HOSTNAME.matcher(s).matches());
        WORDS.put("NAME", s -> Text.NAME.matcher(s).matches());
        WORDS.put("DNSNAME", s -> Text.DNS_NAME.matcher(s.toLowerCase(Locale.ROOT)).matches());
        WORDS.put("TARGET", s -> Ip.parse(s).isPresent() || Text.DNS_NAME.matcher(s.toLowerCase(Locale.ROOT)).matches());
        WORDS.put("VLANS", s -> s.matches("[0-9]+(-[0-9]+)?(,[0-9]+(-[0-9]+)?)*"));
        WORDS.put("SSID", Text::validSsid);
        WORDS.put("KEY", s -> !s.isEmpty());
        WORDS.put("ACL", s -> Text.NAME.matcher(s).matches());
        WORDS.put("PLAYER", s -> s.matches("[A-Za-z0-9_]{1,16}"));
        WORDS.put("*", s -> s.equals("*"));

        ARG_HELP.put("A.B.C.D", "IP address");
        ARG_HELP.put("WORD", "Name");
        ARG_HELP.put("HOSTNAME", "This system's network name");
        ARG_HELP.put("NAME", "Name (letters, digits, - and _)");
        ARG_HELP.put("DNSNAME", "Domain name, e.g. www.lab");
        ARG_HELP.put("TARGET", "IP address or host name");
        ARG_HELP.put("VLANS", "VLAN IDs of the allowed VLANs, e.g. 10,20,30-35");
        ARG_HELP.put("SSID", "Network name (SSID), use \"quotes\" for spaces");
        ARG_HELP.put("KEY", "Pre-shared key");
        ARG_HELP.put("ACL", "Access list name or number");
        ARG_HELP.put("PLAYER", "Player name");
        ARG_HELP.put("LINE", "Text");
        ARG_HELP.put("IFACE", "Interface name, e.g. Gi0/0, Fa0/1, Vlan1");
        ARG_HELP.put("*", "All bindings");

        String[][] kw = {
                {"enable", "Turn on privileged commands"}, {"disable", "Turn off privileged commands"},
                {"exit", "Exit from the EXEC / current mode"}, {"logout", "Exit from the EXEC"},
                {"end", "Exit to privileged EXEC mode"}, {"configure", "Enter configuration mode"},
                {"terminal", "Configure from the terminal"}, {"ping", "Send echo messages"},
                {"traceroute", "Trace route to destination"}, {"show", "Show running system information"},
                {"running-config", "Current operating configuration"},
                {"startup-config", "Contents of startup configuration"},
                {"ip", "Global IP configuration subcommands"}, {"interface", "Select an interface to configure"},
                {"interfaces", "Interface status and configuration"}, {"brief", "Brief summary"},
                {"route", "Establish static routes / IP routing table"},
                {"access-lists", "List access lists"}, {"access-list", "Add an access list entry"},
                {"arp", "ARP table"}, {"vlan", "VLAN commands"}, {"mac", "MAC configuration"},
                {"address-table", "MAC forwarding table"}, {"trunk", "Trunk information / trunking mode"},
                {"log", "Show the contents of the logging buffer"}, {"logging", "Show the contents of the logging buffer"},
                {"version", "System hardware and software status"}, {"write", "Write running configuration"},
                {"memory", "Write to NV memory"}, {"copy", "Copy from one file to another"},
                {"clear", "Reset functions"}, {"counters", "Clear access list counters"},
                {"hostname", "Set system's network name"}, {"secret", "Assign the privileged level secret"},
                {"line", "Configure a terminal line"}, {"console", "Primary terminal line"},
                {"vty", "Virtual terminal (ssh / telnet)"}, {"password", "Set a password"},
                {"login", "Enable password checking"}, {"no", "Negate a command or set its defaults"},
                {"do", "To run exec commands in config mode"}, {"address", "Set the IP address of an interface"},
                {"shutdown", "Shutdown the selected interface"}, {"description", "Interface specific description"},
                {"encapsulation", "Set encapsulation type for an interface"}, {"dot1q", "IEEE 802.1Q Virtual LAN"},
                {"helper-address", "Specify a destination address for UDP broadcasts (DHCP relay)"},
                {"access-group", "Specify access control for packets"}, {"in", "inbound packets"},
                {"out", "outbound packets"}, {"standard", "Standard Access List"},
                {"extended", "Extended Access List"}, {"permit", "Specify packets to forward"},
                {"deny", "Specify packets to reject"}, {"remark", "Access list entry comment"},
                {"default-gateway", "Specify default gateway (if not routing IP)"},
                {"switchport", "Set switching mode characteristics"}, {"mode", "Set trunking mode of the interface"},
                {"access", "Set access mode characteristics of the interface"},
                {"native", "Set trunking native characteristics when interface is in trunking mode"},
                {"allowed", "Set allowed VLAN characteristics when interface is in trunking mode"},
                {"all", "all VLANs"}, {"add", "add VLANs to the current list / add an entry"},
                {"remove", "remove VLANs from the current list / remove an entry"},
                {"except", "all VLANs except the following"}, {"none", "no VLANs"},
                {"name", "Ascii name of the VLAN"}, {"dhcp", "DHCP configuration"}, {"pool", "Configure DHCP address pools"},
                {"binding", "DHCP address bindings"}, {"network", "Network number and mask"},
                {"default-router", "Default routers"}, {"dns-server", "DNS servers"}, {"start", "First address to lease"},
                {"max-users", "Maximum number of addresses to lease"}, {"lease", "Address lease time (minutes)"},
                {"service", "Turn a service on or off"}, {"on", "Switch on"}, {"off", "Switch off"},
                {"dns", "DNS records"}, {"wifi", "Wi-Fi settings"}, {"ssid", "Network name"},
                {"security", "Wi-Fi security"}, {"open", "No encryption"}, {"wpa2", "WPA2-Personal (pre-shared key)"},
                {"channel", "Radio channel (1, 6 or 11)"}, {"radio", "The radio"}, {"connect", "Join a Wi-Fi network"},
                {"wired", "Use the wired NIC (FastEthernet0)"}, {"set", "Change a setting"},
                {"radius", "Detection radius in blocks"}, {"players-only", "Count only players"},
                {"redstone", "Redstone output while active"}, {"sky", "Measure daylight instead of block light"},
                {"player", "Player list of the detector"}, {"sensor", "Sensor reading"},
                {"toggle", "Toggle the output"}, {"pulse", "Short redstone pulse"}, {"use", "Use the block in front"},
                {"storage", "Storages"}, {"scenario", "Scenario controller"}, {"help", "Description of the interactive help system"},
                {"domain-lookup", "Enable IP Domain Name System hostname translation"},
                {"repeat", "Repeat count"}, {"dns-server", "DNS server"}, {"default-gateway", "Default gateway"},
                {"key", "Pre-shared key"}, {"control", "Send a CONTROL command to a device"},
                {"exec-timeout", "Set the EXEC timeout"}, {"password-encryption", "Encrypt system passwords"},
                {"classless", "Follow classless routing forwarding rules"},
                {"telnet", "Open a telnet connection"}, {"ssh", "Open a secure shell client connection"},
        };
        for (String[] k : kw) {
            KW_HELP.putIfAbsent(k[0], k[1]);
        }
    }

    final Type type;
    /** Keyword (lower case) or placeholder text ("A.B.C.D", "WORD", "<1-99>"). */
    final String word;
    String help;
    int min;
    int max;
    final List<Cmd> kids = new ArrayList<>();
    @Nullable Handler run;

    private Cmd(Type type, String word, String help) {
        this.type = type;
        this.word = word;
        this.help = help;
    }

    static Cmd root() {
        return new Cmd(Type.KW, "", "");
    }

    /** Adds a command path (see the class comment) ending in a handler. Returns this for chaining. */
    Cmd add(String spec, Handler h) {
        node(spec).run = h;
        return this;
    }

    /** Creates (or finds) the node of a path without a handler. */
    Cmd node(String spec) {
        Cmd n = this;
        for (String raw : spec.trim().split(" +")) {
            String tok = raw;
            String help = null;
            int hash = raw.indexOf('#');
            if (hash > 0) {
                tok = raw.substring(0, hash);
                help = raw.substring(hash + 1).replace('_', ' ');
            }
            Cmd next = null;
            for (Cmd k : n.kids) {
                if (k.word.equals(tok)) {
                    next = k;
                    break;
                }
            }
            if (next == null) {
                next = create(tok);
                n.kids.add(next);
            }
            if (help != null) {
                next.help = help;
            }
            n = next;
        }
        return n;
    }

    private static Cmd create(String tok) {
        if (tok.equals("A.B.C.D")) {
            return new Cmd(Type.IP, tok, ARG_HELP.get(tok));
        }
        if (tok.equals("LINE")) {
            return new Cmd(Type.REST, tok, ARG_HELP.get(tok));
        }
        if (tok.equals("IFACE")) {
            return new Cmd(Type.IFACE, tok, ARG_HELP.get(tok));
        }
        if (tok.startsWith("<") && tok.endsWith(">")) {
            Cmd c = new Cmd(Type.INT, tok, "Number");
            String[] r = tok.substring(1, tok.length() - 1).split("-");
            c.min = Integer.parseInt(r[0]);
            c.max = Integer.parseInt(r[1]);
            return c;
        }
        if (WORDS.containsKey(tok)) {
            return new Cmd(Type.WORD, tok, ARG_HELP.getOrDefault(tok, ""));
        }
        return new Cmd(Type.KW, tok.toLowerCase(Locale.ROOT), KW_HELP.getOrDefault(tok.toLowerCase(Locale.ROOT), ""));
    }

    private boolean accepts(String tok) {
        return switch (type) {
            case KW -> false;
            case IP -> Ip.parse(tok).isPresent();
            case INT -> {
                if (!tok.matches("[0-9]{1,9}")) {
                    yield false;
                }
                int v = Integer.parseInt(tok);
                yield v >= min && v <= max;
            }
            case WORD -> WORDS.get(word).test(tok);
            case IFACE -> IfName.parse(tok) != null;
            case REST -> true;
        };
    }

    // ================================================================== tokens

    record Tok(String text, int pos) {
    }

    /**
     * Splits on blanks; "double quotes" group words (the quotes are dropped). Inside quotes a backslash escapes the
     * next character (a quote or a backslash).
     */
    static List<Tok> tokenize(String line) {
        List<Tok> out = new ArrayList<>();
        int i = 0;
        int n = line.length();
        while (i < n) {
            while (i < n && line.charAt(i) == ' ') {
                i++;
            }
            if (i >= n) {
                break;
            }
            int start = i;
            StringBuilder b = new StringBuilder();
            if (line.charAt(i) == '"') {
                i++;
                while (i < n && line.charAt(i) != '"') {
                    if (line.charAt(i) == '\\' && i + 1 < n) {
                        i++;
                    }
                    b.append(line.charAt(i++));
                }
                i++; // closing quote (or end)
            } else {
                while (i < n && line.charAt(i) != ' ') {
                    b.append(line.charAt(i++));
                }
            }
            out.add(new Tok(b.toString(), start));
        }
        return out;
    }

    // ================================================================== parsing

    /** Parse outcome: a node with a handler and its words, or error lines. */
    static final class Result {
        @Nullable Cmd node;
        final List<String> words = new ArrayList<>();
        /** Offset of the REST argument in the line (-1 = none). */
        int restPos = -1;
        @Nullable List<String> error;
        /** The failing token was the first one (for IOS "unknown command" handling). */
        boolean firstWord;

        boolean ok() {
            return error == null;
        }
    }

    private static List<String> invalid(int col) {
        return List.of(" ".repeat(Math.max(0, col)) + "^", "% Invalid input detected at '^' marker.");
    }

    /**
     * Walks the tree over the tokens. complete = the line must end at a node with a handler (otherwise
     * "% Incomplete command."); help parsing passes false.
     */
    static Result parse(Cmd root, String line, int promptLen, boolean complete) {
        Result r = new Result();
        List<Tok> toks = tokenize(line);
        Cmd n = root;
        for (int i = 0; i < toks.size(); i++) {
            Tok t = toks.get(i);
            String low = t.text().toLowerCase(Locale.ROOT);
            Cmd exact = null;
            List<Cmd> pre = new ArrayList<>();
            Cmd arg = null;
            Cmd iface2 = null;
            for (Cmd k : n.kids) {
                if (k.type == Type.KW) {
                    if (k.word.equals(low)) {
                        exact = k;
                    } else if (!low.isEmpty() && k.word.startsWith(low)) {
                        pre.add(k);
                    }
                } else if (arg == null && k.accepts(t.text())) {
                    arg = k;
                } else if (k.type == Type.IFACE && i + 1 < toks.size()
                        && IfName.parse(t.text() + toks.get(i + 1).text()) != null) {
                    iface2 = k;
                }
            }
            Cmd next;
            if (exact != null) {
                next = exact;
            } else if (pre.size() == 1) {
                next = pre.get(0);
            } else if (arg != null) {
                next = arg;
            } else if (iface2 != null) {
                r.words.add(t.text() + toks.get(++i).text());
                n = iface2;
                continue;
            } else if (pre.size() > 1) {
                r.error = List.of("% Ambiguous command:  \"" + line.substring(0, t.pos() + t.text().length()).trim() + "\"");
                r.firstWord = i == 0;
                return r;
            } else {
                r.error = invalid(promptLen + t.pos());
                r.firstWord = i == 0;
                return r;
            }
            if (next.type == Type.REST) {
                r.words.add(line.substring(t.pos()).trim());
                r.restPos = t.pos();
                n = next;
                break;
            }
            r.words.add(next.type == Type.KW ? next.word : t.text());
            n = next;
        }
        r.node = n;
        if (complete && n.run == null) {
            r.error = List.of(n == root ? "" : "% Incomplete command.");
            if (n == root) {
                r.error = List.of();
            }
        }
        return r;
    }

    /** The {@code ?} help for a line that ended with '?' (the '?' already removed). */
    static List<String> help(Cmd root, String line, int promptLen) {
        List<String> out = new ArrayList<>();
        boolean listAll = line.isEmpty() || line.endsWith(" ");
        if (listAll) {
            Result r = parse(root, line, promptLen, false);
            if (!r.ok()) {
                return r.error;
            }
            Cmd n = r.node;
            if (n.type == Type.REST && n != root) {
                out.add("  <cr>");
                return out;
            }
            int w = 8;
            for (Cmd k : n.kids) {
                w = Math.max(w, k.word.length());
            }
            for (Cmd k : n.kids) {
                out.add("  " + pad(k.word, w + 2) + k.help);
            }
            if (n.run != null) {
                out.add("  <cr>");
            }
            return out;
        }
        // partial word: list the keywords it could still become
        int cut = line.lastIndexOf(' ') + 1;
        String partial = line.substring(cut).toLowerCase(Locale.ROOT);
        Result r = parse(root, line.substring(0, cut), promptLen, false);
        if (!r.ok()) {
            return r.error;
        }
        StringBuilder b = new StringBuilder();
        for (Cmd k : r.node.kids) {
            if (k.type == Type.KW && k.word.startsWith(partial)) {
                b.append(k.word).append("  ");
            } else if (k.type != Type.KW && k.accepts(line.substring(cut))) {
                b.append(k.word).append("  ");
            }
        }
        if (b.isEmpty()) {
            return invalid(promptLen + cut);
        }
        out.add(b.toString().stripTrailing());
        return out;
    }

    static String pad(String s, int w) {
        return s.length() >= w ? s + " " : s + " ".repeat(w - s.length());
    }

    /** Words after a parse, with typed accessors. */
    static final class Args {
        final List<String> w;
        final int restPos;

        Args(List<String> w, int restPos) {
            this.w = w;
            this.restPos = restPos;
        }

        int size() {
            return w.size();
        }

        String get(int i) {
            return i < w.size() ? w.get(i) : "";
        }

        String last() {
            return w.isEmpty() ? "" : w.get(w.size() - 1);
        }

        boolean neg() {
            return !w.isEmpty() && w.get(0).equals("no");
        }

        boolean has(String kw) {
            return w.contains(kw);
        }

        /** Index of a keyword, or -1. */
        int at(String kw) {
            return w.indexOf(kw);
        }

        int ip(int i) {
            return Ip.parse(get(i)).orElse(0);
        }

        int num(int i) {
            try {
                return Integer.parseInt(get(i));
            } catch (NumberFormatException e) {
                return 0;
            }
        }

        /** The word after a keyword ("" if none). */
        String after(String kw) {
            int i = at(kw);
            return i < 0 ? "" : get(i + 1);
        }
    }
}
