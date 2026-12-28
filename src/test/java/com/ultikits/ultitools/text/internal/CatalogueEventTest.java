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

    @ParameterizedTest
    @ValueSource(strings = {"<hover:show_item:diamond_swrod>Sword</hover>", "<hover:show_item:'minecraft:stonne'>x</hover>",
            "<hover:show_entity:'minecraft:pigg':00000000-0000-0000-0000-000000000001>x</hover>",
            "<click:open_url:'ftp://example.org'>x</click>", "<click:change_page:no>x</click>"})
    void invalidEventsAreLiteralAndWarnOnce(String template) {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        try {
            var renderer = renderer(template);
            assertThat(renderer.render(Text.of(key), Locale.ENGLISH)).isEqualTo(Component.text(template));
            assertThat(renderer.render(Text.of(key, Arg.string("unused", "a")), Locale.ENGLISH)).isEqualTo(Component.text(template));
            verify(logger).log(argThat((LogRecord record) -> record.getParameters()[0].equals(key.translationKey())
                    && record.getParameters()[1].equals("en")));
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
            standardTagsStillWorkWithoutServer(template);
        } finally {
            MockBukkitHelper.safeUnmock();
        }
    }
}
