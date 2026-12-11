package com.ultikits.ultitools.config.document;

import com.ultikits.ultitools.config.document.OperatorFileWriter.Step;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class OperatorFileWriterDependencyTest {

    @Test
    void valueVerificationInvokesTheSuppliedSelfCheckHook() throws ConfigParseException {
        String rendered = "setting: 1\n";
        ConfigDocument document = ConfigDocument.parse(rendered);
        IllegalStateException failure = new IllegalStateException("injected self-check failure");
        OperatorWriteVerification verifier = new OperatorWriteVerification(step -> {
            assertThat(step).isEqualTo(Step.SELF_CHECK);
            throw failure;
        });

        assertThatThrownBy(() -> verifier.verifyValues(document, document, rendered, List.of(), List.of(), true))
                .isSameAs(failure);
    }

    @Test
    void separateWritersUseTheSuppliedLoggerAndShareTheWarningHistory(@TempDir Path directory) throws Exception {
        Path file = Files.createFile(directory.resolve("config.yml")).toRealPath();
        OwnedPaths owned = OwnedPaths.builder().value(List.of("setting")).build();
        Logger logger = mock(Logger.class);
        Set<Path> warnedAnchored = new HashSet<>();

        var first = new OperatorFileWriter(logger, warnedAnchored).refuseAnchored(file, owned);
        var repeated = new OperatorFileWriter(logger, warnedAnchored).refuseAnchored(file, owned);

        assertThat(first.outcome()).isEqualTo(OperatorFileWriter.Outcome.REFUSED);
        assertThat(repeated.reason()).isEqualTo(first.reason());
        assertThat(warnedAnchored).containsExactly(file);
        verify(logger).warning("Configuration file " + file + " was not written: " + first.reason()
                + " (named once per server run; the declared defaults are used for keys the file lacks)"
                + ". Keys this write owns: setting. The values in memory are used; the file is unchanged.");
    }
}
