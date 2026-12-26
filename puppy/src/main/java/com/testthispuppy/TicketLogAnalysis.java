package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;

/** Explicit local log intake for a ticket, using the existing deterministic log analyzer. */
public final class TicketLogAnalysis {
    private TicketLogAnalysis() {}
    public static void main(String[] args) throws Exception {
        if (args.length == 0 && System.getenv("TTP_TICKET_LOG") != null && System.getenv("TTP_TICKET_LOG_RECEIPT") != null) args = new String[]{System.getenv("TTP_TICKET_LOG"), System.getenv("TTP_TICKET_LOG_RECEIPT")};
        if (args.length != 2) throw new IllegalArgumentException("Usage: TicketLogAnalysis LOG NEW_JSON");
        Path input = Path.of(args[0]), output = Path.of(args[1]);
        if (!input.isAbsolute() || !output.isAbsolute() || !Files.isRegularFile(input)
                || Files.size(input) > 10_000_000L) {
            throw new IllegalArgumentException("Choose an absolute local log under 10 MB and a new output file.");
        }
        var summary = LogAnalyzer.analyze(Files.readString(input), List.of());
        var receipt = Map.of("version", 1, "source", input.getFileName().toString(),
                "findings", summary.findings(), "errorLines", summary.errorLines(),
                "notice", "Observed exception causes and stack locations only; implementation root cause and repair require review.");
        var json = new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(receipt);
        Files.writeString(output, json, StandardOpenOption.CREATE_NEW);
    }
}
