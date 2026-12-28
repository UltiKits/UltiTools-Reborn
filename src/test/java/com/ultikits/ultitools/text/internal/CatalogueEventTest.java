package com.ultikits.ultitools.text.internal;

import com.ultikits.ultitools.text.*;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Logger;
import java.util.logging.LogRecord;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class CatalogueEventTest {
    private final Logger logger = mock(Logger.class);
    private final MessageKey key = MessageKey.of("demo", "test");
    private MessageRenderer renderer(String template) {
        Catalogue catalogue = new Catalogue.Builder("demo", Locale.ENGLISH).put(Locale.ENGLISH, "test", template).build();
        return new MessageRenderer(ns -> catalogue, new FixedLocaleResolver(Locale.ENGLISH, Optional.empty()), logger);
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> badEvents() {
        return java.util.stream.Stream.of("<hover:show_item:diamond:100>x</hover>", "<hover:show_item:diamond:0>x</hover>",
            "<hover:show_item:air>x</hover>", "<hover:show_item:diamond:1:'minecraft:custom_nam':x>x</hover>",
            "<click:suggest_command:'/a\n/b'>x</click>", "<click:open:x>x</click>",
            "<hover:show_item:diamond_swrod>Sword</hover>", "<hover:show_item:'minecraft:stonne'>x</hover>",
            "<hover:show_entity:'minecraft:pigg':00000000-0000-0000-0000-000000000001>x</hover>",
            "<click:open_url:'ftp://example.org'>x</click>", "<click:change_page:no>x</click>")
            .flatMap(tag -> java.util.stream.Stream.of(org.junit.jupiter.params.provider.Arguments.of(tag, true),
                    org.junit.jupiter.params.provider.Arguments.of(tag, false)));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("badEvents")
    void invalidEventsAreLiteralAndWarnOnce(String template, boolean withName) {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        try {
            when(logger.getName()).thenReturn("demo");
            var renderer = renderer("<green>Hi " + (withName ? "<name>" : "Alex") + " " + template);
            Text message = withName ? Text.of(key, Arg.string("name", "Alex")) : Text.of(key);
            for (int i = 0; i < 2; i++) {
                assertThat(ComponentRuns.of(renderer.render(message, Locale.ENGLISH)))
                        .isEqualTo("[Hi Alex " + template.replace("\n", "⏎") + "|green]");
            }
            verify(logger).log(argThat((LogRecord record) -> record.getParameters()[0].equals(key.translationKey())
                    && record.getParameters()[1].equals("en") && "demo".equals(record.getLoggerName())));
        } finally {
            MockBukkitHelper.safeUnmock();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"<hover:show_item:'minecraft:stone'>x</hover>", "<selector:@s>", "<score:a:b>",
            "<nbt:entity:'@s':Health>", "<click:run_command:'/help'>x</click>"})
    void standardTagsStillWorkWithoutServer(String template) {
        var expected = MiniMessage.miniMessage().deserialize(template);
        assertThat(expected).isNotEqualTo(Component.text(template));
        assertThat(renderer(template).render(Text.of(key), Locale.ENGLISH)).isEqualTo(expected);
        verifyNoInteractions(logger);
    }

    @ParameterizedTest
    @ValueSource(strings = {"<hover:show_item:stone:2>x</hover>",
            "<hover:show_entity:'minecraft:pig':00000000-0000-0000-0000-000000000001>x</hover>"})
    void knownRegistryKeysKeepTheirHover(String template) {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        try {
            assertThat(renderer(template).render(Text.of(key), Locale.ENGLISH))
                    .isEqualTo(MiniMessage.miniMessage().deserialize(template));
            verifyNoInteractions(logger);
        } finally {
            MockBukkitHelper.safeUnmock();
        }
    }
}
