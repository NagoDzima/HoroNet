package io.github.horonet.net.cli;

import java.util.List;

/** What one command line produced: output lines and the prompt to show next. */
public record CliResult(String prompt, List<String> lines) {
    public static CliResult of(String prompt, String... lines) {
        return new CliResult(prompt, List.of(lines));
    }
}
