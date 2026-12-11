package com.ultikits.ultitools.config.document;

import com.ultikits.ultitools.config.document.OperatorFileWriter.Outcome;
import com.ultikits.ultitools.config.document.OperatorFileWriter.Step;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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

    @ParameterizedTest
    @EnumSource(value = Outcome.class, names = {"REFUSED", "FILE_CHANGED"})
    void strictPreflightUsesTheSuppliedLogger(Outcome expected, @TempDir Path directory) throws Exception {
        Path file = directory.resolve("config.yml");
        if (expected == Outcome.REFUSED) {
            Files.createDirectory(file);
        }
        OwnedPaths owned = OwnedPaths.builder().value(List.of("setting")).build();
        Logger logger = mock(Logger.class);
        var writer = new OperatorFileWriter(logger, new HashSet<>());

        var result = writer.writeStrict(file, owned, "snapshot", document -> document.set(List.of("setting"), 2),
                step -> { throw new AssertionError(step); });

        assertThat(result.outcome()).isEqualTo(expected);
        verify(logger).warning("Configuration file " + file + " was not written: " + result.reason()
                + ". Keys this write owns: setting. The values in memory are used; the file is unchanged.");
    }

    @Test
    void strictVerificationInvokesTheSuppliedEditAndRenderHooks(@TempDir Path directory) throws Exception {
        String original = "setting: 1\n";
        Path file = Files.writeString(directory.resolve("config.yml"), original);
        List<String> setting = List.of("setting");
        OwnedPaths owned = OwnedPaths.builder().value(setting).build();
        var writer = new OperatorFileWriter(mock(Logger.class), new HashSet<>());
        List<Step> steps = new ArrayList<>();

        var result = writer.writeStrict(file, owned, ConfigDocument.load(file).fingerprint(),
                document -> document.set(setting, 2), step -> {
                    steps.add(step);
                    if (step == Step.RENDER) {
                        throw new IllegalStateException("injected render failure");
                    }
                });

        assertThat(steps).containsExactly(Step.EDIT, Step.RENDER);
        assertThat(result.outcome()).isEqualTo(Outcome.REFUSED);
        assertThat(Files.readString(file)).isEqualTo(original);
    }
}
