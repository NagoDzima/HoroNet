package io.github.horonet.net.cli;

import java.util.ArrayDeque;
import java.util.Deque;

/** One player's console on one device: a stack of shells (ssh / telnet push remote ones). */
final class Session {
    static final int MAX_DEPTH = 5;

    private final Deque<Shell> stack = new ArrayDeque<>();
    long lastUsed;

    Session(Shell base) {
        stack.push(base);
    }

    Shell top() {
        return stack.peek();
    }

    Shell base() {
        return stack.peekLast();
    }

    int depth() {
        return stack.size();
    }

    boolean push(Shell s) {
        if (stack.size() >= MAX_DEPTH) {
            return false;
        }
        stack.push(s);
        return true;
    }

    /** Removes the top shell (never the base one). */
    Shell pop() {
        return stack.size() > 1 ? stack.pop() : stack.peek();
    }
}
