package com.ultikits.ultitools.text.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.LocaleResolver;
import com.ultikits.ultitools.text.Text;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.junit.jupiter.api.Test;

class MessageRenderingCostTest {
    private static volatile Object sink;

    private final Logger logger = Logger.getAnonymousLogger();
    private final Audience chinese = new Audience() { };
    private final LocaleResolver resolver = new LocaleResolver() {
        public Locale resolve(Audience viewer) { return viewer == chinese ? Locale.CHINA : Locale.US; }
        public Locale fallback() { return Locale.ENGLISH; }
        public Optional<Locale> forced() { return Optional.empty(); }
    };

    private Catalogue catalogue(String greeting) {
        return new Catalogue.Builder("sample", Locale.ENGLISH)
                .put(Locale.ENGLISH, "hello", "<green>" + greeting)
                .put(Locale.CHINESE, "hello", "<green>你好")
                .put(Locale.ENGLISH, "welcome", "<red>Hello <who>")
                .put(Locale.CHINESE, "welcome", "<red>你好 <who>").build();
    }

    @Test
    void reuseFollowsPublicationRollbackAndWithdrawal() {
        try (var engine = new TextEngine(resolver, logger)) {
            var messages = engine.messagesFor("sample");
            var hello = messages.text("hello");
            engine.publish(catalogue("Hello"), this);
            Catalogue snapshot = engine.catalogue("sample");
            assertThat(snapshot.knownKey("hello")).isSameAs(snapshot.knownKey("hello")).isEqualTo(messages.key("hello"));
            Component original = messages.render(hello, Locale.US);
            assertThat(original).isEqualTo(MiniMessage.miniMessage().deserialize("<green>Hello"));
            assertThat(messages.render(hello, Locale.UK)).isSameAs(original);
            assertThat(messages.render(hello, Locale.CHINA)).isEqualTo(MiniMessage.miniMessage().deserialize("<green>你好"));
            Object replacement = new Object();
            engine.publish(catalogue("New"), replacement);
            assertThat(messages.render(hello, Locale.US)).isEqualTo(MiniMessage.miniMessage().deserialize("<green>New"));
            assertThat(engine.catalogue("sample").knownKey("hello")).isNotSameAs(snapshot.knownKey("hello"));
            engine.rollback("sample", replacement);
            assertThat(messages.render(hello, Locale.US)).isSameAs(original);
            engine.publish(catalogue("Reload"), this);
            assertThat(messages.render(hello, Locale.US)).isEqualTo(MiniMessage.miniMessage().deserialize("<green>Reload"));
            engine.withdraw("sample", this);
            assertThat(engine.translator().canTranslate("sample:hello", Locale.US)).isFalse();
            assertThat(messages.render(hello, Locale.US)).isEqualTo(Component.text("sample:hello"));
        }
    }

    @Test
    void oneRenderPerLocalePerCallWithEveryCallbackInOrder() {
        try (var engine = new TextEngine(resolver, logger)) {
            engine.publish(catalogue("Hello"), this);
            var messages = engine.messagesFor("sample");
            Audience first = new Audience() { };
            Audience last = new Audience() { };
            var random = new Random(1702);
            for (int i = 0; i < 100; i++) {
                String name = "<blue>" + random.nextInt();
                Text text = messages.text("welcome", Arg.string("who", name));
                List<Component> results = new ArrayList<>();
                List<Audience> recipients = new ArrayList<>();
                messages.forEachRecipient(Audience.audience(first, chinese, last), text, (recipient, result) -> {
                    recipients.add(recipient);
                    results.add(result);
                });
                assertThat(recipients).containsExactly(first, chinese, last);
                var en = Component.text("Hello " + name, NamedTextColor.RED);
                var zh = Component.text("你好 " + name, NamedTextColor.RED);
                assertThat(results).containsExactly(en, zh, en);
                assertThat(results.getLast()).isSameAs(results.getFirst());
                assertThat(messages.render(text, Locale.US)).isNotSameAs(results.getFirst());
            }
        }
    }

    @Test
    void vanillaMissesAvoidExceptionAllocation() {
        try (var engine = new TextEngine(resolver, logger)) {
            engine.publish(catalogue("Hello"), this);
            for (String key : List.of("", ":", "sample:", ":hello", "sample::hello", "sample:Hello", "sample:a..b")) {
                assertThat(engine.translator().canTranslate(key, Locale.US)).isFalse();
                assertThat(engine.translator().translate(Component.translatable(key), Locale.US)).isNull();
            }
            long bytes = checkAllocation(() -> engine.translator().canTranslate("chat.type.text", Locale.US));
            assertThat(bytes).isLessThan(512);
        }
    }

    @Test
    void argumentNamesAvoidPatternCompilation() {
        assertThat(checkAllocation(() -> Arg.string("player_name-1", "Alex"))).isLessThan(512);
    }

    private static long checkAllocation(java.util.function.Supplier<?> operation) {
        var bean = ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean allocation
                && allocation.isThreadAllocatedMemorySupported() && allocation.isThreadAllocatedMemoryEnabled());
        var counter = (com.sun.management.ThreadMXBean) bean;
        for (int i = 0; i < 5000; i++) sink = operation.get();
        long start = counter.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 5000; i++) sink = operation.get();
        long bytes = counter.getCurrentThreadAllocatedBytes() - start;
        assertThat(sink).isNotNull();
        return bytes / 5000;
    }
}
