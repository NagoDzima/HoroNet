package io.github.horonet.net.cli;

import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import javax.annotation.Nullable;

/** One command interpreter bound to a device: a local console, or a remote (ssh / telnet) one. */
abstract class Shell {
    /** Waiting for a password instead of a command. */
    enum Pending { NONE, LOGIN, ENABLE }

    final NetHost host;
    /** Address of the PC this remote session comes from; null = local console. */
    @Nullable final String vtyFrom;
    Pending pending = Pending.NONE;
    int tries;
    /** The shell wants to be closed (remote: connection closed). */
    boolean closed;

    Shell(NetHost host, @Nullable String vtyFrom) {
        this.host = host;
        this.vtyFrom = vtyFrom;
    }

    boolean remote() {
        return vtyFrom != null;
    }

    /** Prompt of the current mode. */
    abstract String prompt();

    /** Runs one non-blank command line. */
    abstract void exec(Ctx c, String line);

    /** The prompt actually shown (password prompts included). */
    String shownPrompt() {
        return pending == Pending.NONE ? prompt() : "Password:";
    }

    /** A password typed at a password prompt. */
    void password(Ctx c, String line) {
        if (pending == Pending.LOGIN) {
            if (checkLogin(line)) {
                pending = Pending.NONE;
                tries = 0;
                c.blank();
                return;
            }
            if (++tries >= 3) {
                c.p("% Bad passwords");
                closed = true;
            }
        }
    }

    /** vty / remote login password check. */
    boolean checkLogin(String password) {
        NetDeviceBlockEntity be = host.device();
        if (be == null) {
            return false;
        }
        if (be.router != null) {
            return !be.router.vtyPassword.isEmpty() && be.router.vtyPassword.equals(password);
        }
        if (be.sw != null) {
            return !be.sw.vtyPassword.isEmpty() && be.sw.vtyPassword.equals(password);
        }
        return be.checkConsolePassword(password);
    }

    /** Does this device have a password a remote login can use? */
    static boolean hasLoginPassword(NetDeviceBlockEntity be) {
        if (be.router != null) {
            return !be.router.vtyPassword.isEmpty();
        }
        if (be.sw != null) {
            return !be.sw.vtyPassword.isEmpty();
        }
        return be.hasConsolePassword();
    }

    /** A fresh interpreter for a device (by kind). */
    static Shell create(NetHost host, @Nullable String vtyFrom) {
        if (host.kind().isRouter() || host.kind().isSwitch()) {
            return new IosShell(host, vtyFrom);
        }
        if (host.kind() == io.github.horonet.net.Kind.PC || host.kind() == io.github.horonet.net.Kind.TABLET) {
            return new PcShell(host, vtyFrom);
        }
        return new SmallShell(host, vtyFrom);
    }
}
