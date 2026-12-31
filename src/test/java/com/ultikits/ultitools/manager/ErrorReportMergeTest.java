package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.manager.ErrorReportCollector.ErrorReport;

class ErrorReportMergeTest {
    @Test
    void newerReportReplacesTheContext() {
        ErrorReport earlier = report(100, "first", "Alice", "id-a");
        earlier.mergeFrom(report(101, "second", "Bob", "id-b"));
        assertLatestContext(earlier);
    }

    @Test
    void olderReportCannotOverwriteTheContext() {
        ErrorReport latest = report(101, "second", "Bob", "id-b");
        latest.mergeFrom(report(100, "first", "Alice", "id-a"));
        assertLatestContext(latest);
    }

    private static ErrorReport report(long timestamp, String trigger, String player, String uuid) {
        ErrorReport report = new ErrorReport();
        report.timestamp = timestamp;
        report.firstSeenAt = timestamp;
        report.lastSeenAt = timestamp;
        report.triggerDetail = trigger;
        report.playerName = player;
        report.playerUUID = uuid;
        report.count = new AtomicInteger(1);
        return report;
    }

    private static void assertLatestContext(ErrorReport merged) {
        assertThat(merged.getCount()).isEqualTo(2);
        assertThat(merged.timestamp).isEqualTo(101);
        assertThat(merged.triggerDetail).isEqualTo("second");
        assertThat(merged.playerName).isEqualTo("Bob");
        assertThat(merged.playerUUID).isEqualTo("id-b");
    }
}
