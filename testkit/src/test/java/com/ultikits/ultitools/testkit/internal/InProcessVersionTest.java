package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class InProcessVersionTest {
    @Test
    void acceptsDifferentPatchAndSnapshotOnTheSameLine() {
        assertThatCode(() -> FrameworkBoot.requireMatchingVersions("7.1.0", "7.1.1")).doesNotThrowAnyException();
        assertThatCode(() -> FrameworkBoot.requireMatchingVersions("7.1.0-SNAPSHOT", "7.1.0")).doesNotThrowAnyException();
    }

    @Test
    void refusesOtherLinesAndIdentifiesTheRightKit() {
        assertThatThrownBy(() -> FrameworkBoot.requireMatchingVersions("7.1.0", "7.2.1"))
                .hasMessageContaining("ULTI-TEST-INPROC-002").hasMessageContaining("Use ultitools-testkit 7.2.x");
        assertThatThrownBy(() -> FrameworkBoot.requireMatchingVersions("7.1.0", "8.1.0"))
                .hasMessageContaining("Use ultitools-testkit 8.1.x");
    }
}
