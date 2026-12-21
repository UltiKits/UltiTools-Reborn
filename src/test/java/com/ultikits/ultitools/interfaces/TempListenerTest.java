package com.ultikits.ultitools.interfaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExpEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.RegisteredListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import java.util.concurrent.TimeUnit;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.interfaces.TempListener.DefaultTempListenerBuilder;
import com.ultikits.ultitools.interfaces.impl.SimpleTempListener;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;

import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/**
 * TempListener 接口测试 - 使用 MockBukkit
 */
@DisplayName("TempListener 接口测试")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class TempListenerTest {

    private ServerMock server;
    private UltiTools listenerOwner;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin();
        listenerOwner = TestHelper.mockUltiToolsInstance();
    }

    @AfterEach
    void tearDown() {
        try {
            if (listenerOwner != null) {
                HandlerList.unregisterAll(listenerOwner);
            }
        } finally {
            MockBukkitHelper.safeUnmock();
        }
    }

    static class MissingList extends Event {
        private static final HandlerList HANDLERS = new HandlerList();
        @Override public HandlerList getHandlers() { return HANDLERS; }
    }

    static class PackageEvent extends MissingList {
        static HandlerList getHandlerList() { return MissingList.HANDLERS; }
    }

    static class ParentEvent extends MissingList {
        protected static HandlerList getHandlerList() { return MissingList.HANDLERS; }
    }

    static class ChildEvent extends ParentEvent {}

    @Test
    void missingHandlerListKeepsBukkitException() {
        var listener = TempListener.common(MissingList.class).eventHandler(event -> true).build();
        assertThatThrownBy(listener::register).isInstanceOf(IllegalPluginAccessException.class);
    }

    @Test
    void nonPublicHandlerListsSupportRegistrationAndRemoval() {
        for (Event event : new Event[]{new PackageEvent(), new ChildEvent()}) {
            var hits = new AtomicInteger();
            var listener = TempListener.common(event.getClass()).eventHandler(e -> hits.incrementAndGet() > 1).build();
            listener.register();
            server.getPluginManager().callEvent(event);
            assertThat(hits.get()).isOne();
            listener.unregister();
            server.getPluginManager().callEvent(event);
            assertThat(hits.get()).isOne();
            listener.register();
            server.getPluginManager().callEvent(event);
            assertThat(hits.get()).isEqualTo(2);
        }
    }

    @Test
    void sharedHandlerListSkipsUnrelatedEventsBeforeFiltering() throws Exception {
        var filtered = new AtomicInteger();
        var handled = new AtomicInteger();
        var listener = TempListener.common(BlockBreakEvent.class)
                .filter(event -> filtered.incrementAndGet() == 1)
                .eventHandler(event -> handled.incrementAndGet() == 1)
                .build();
        listener.register();
        var block = mock(Block.class);
        var other = new BlockExpEvent(block, 1);
        var match = new BlockBreakEvent(block, mock(Player.class));
        assertThat(match.getHandlers()).isSameAs(other.getHandlers());
        var entry = java.util.Arrays.stream(other.getHandlers().getRegisteredListeners())
                .filter(candidate -> candidate.getListener() == listener).findFirst().orElseThrow();

        assertThatCode(() -> entry.callEvent(other)).doesNotThrowAnyException();
        assertThat(filtered.get()).isZero();
        assertThat(handled.get()).isZero();
        entry.callEvent(match);
        assertThat(filtered.get()).isOne();
        assertThat(handled.get()).isOne();
        assertThat(match.getHandlers().getRegisteredListeners()).doesNotContain(entry);
    }

    @Test
    void unregisterOnlyTouchesTheTemporaryListenersOwnList() {
        var listener = TempListener.common(BlockBreakEvent.class).eventHandler(event -> false).build();
        listener.register();
        var other = new RegisteredListener(listener, (ignored, event) -> { }, EventPriority.NORMAL, listenerOwner, false);
        PlayerQuitEvent.getHandlerList().register(other);
        assertThat(BlockExpEvent.getHandlerList().getRegisteredListeners())
                .extracting(RegisteredListener::getListener).contains(listener);
        listener.unregister();
        assertThat(BlockExpEvent.getHandlerList().getRegisteredListeners())
                .extracting(RegisteredListener::getListener).doesNotContain(listener);
        assertThat(PlayerQuitEvent.getHandlerList().getRegisteredListeners()).contains(other);
    }

    @Nested
    @DisplayName("DefaultTempListenerBuilder 测试")
    class DefaultTempListenerBuilderTests {

        @Test
        @DisplayName("应该创建默认优先级的监听器")
        void shouldCreateListenerWithDefaultPriority() {
            // Arrange
            DefaultTempListenerBuilder<PlayerJoinEvent> builder = TempListener.common(PlayerJoinEvent.class);

            // Act
            TempListener listener = builder
                    .eventHandler(event -> false)
                    .build();

            // Assert
            assertThat(listener).isNotNull();
            assertThat(listener).isInstanceOf(SimpleTempListener.class);
        }

        @Test
        @DisplayName("应该设置自定义优先级")
        void shouldSetCustomPriority() {
            // Arrange & Act
            DefaultTempListenerBuilder<PlayerJoinEvent> builder = TempListener.common(PlayerJoinEvent.class)
                    .priority(EventPriority.HIGH)
                    .eventHandler(event -> false);

            TempListener listener = builder.build();

            // Assert
            assertThat(listener).isNotNull();
            SimpleTempListener<?> simpleListener = (SimpleTempListener<?>) listener;
            assertThat(simpleListener.getPriority()).isEqualTo(EventPriority.HIGH);
        }

        @Test
        @DisplayName("应该设置过滤器 (SILENT-12: build() 必须传递过滤器)")
        void shouldSetFilter() {
            // Arrange
            AtomicBoolean filterCalled = new AtomicBoolean(false);
            AtomicBoolean eventHandled = new AtomicBoolean(false);

            // Act - the filter rejects every event
            TempListener listener = TempListener.common(PlayerJoinEvent.class)
                    .filter(event -> {
                        filterCalled.set(true);
                        return false;
                    })
                    .eventHandler(event -> {
                        eventHandled.set(true);
                        return false;
                    })
                    .build();
            listener.register();

            server.addPlayer("RejectedByFilter");

            // Assert - the filter set via .build() was actually consulted, and a rejected
            // event never reaches the handler. On the pre-fix build() (which drops the
            // filter to its (ignored) -> true default) this assertion fails: filterCalled
            // stays false and eventHandled becomes true.
            assertThat(filterCalled.get()).isTrue();
            assertThat(eventHandled.get()).isFalse();
        }

        @Test
        @DisplayName("build() 的监听器应该恰好处理一次被过滤器接受的事件")
        void shouldHandleAcceptedEventExactlyOnceViaBuild() {
            // Arrange
            AtomicInteger handledCount = new AtomicInteger(0);

            // Act
            TempListener listener = TempListener.common(PlayerJoinEvent.class)
                    .filter(event -> true)
                    .eventHandler(event -> {
                        handledCount.incrementAndGet();
                        return false;
                    })
                    .build();
            listener.register();

            server.addPlayer("AcceptedByFilter");

            // Assert
            assertThat(handledCount.get()).isEqualTo(1);
        }

        @Test
        @DisplayName("未调用 .filter(...) 时 build() 的监听器应该处理所有事件")
        void shouldHandleAllEventsWhenNoFilterSetViaBuild() {
            // Arrange
            AtomicInteger handledCount = new AtomicInteger(0);

            // Act - no .filter(...) call: the field default (ignored) -> true must still apply
            TempListener listener = TempListener.common(PlayerJoinEvent.class)
                    .eventHandler(event -> {
                        handledCount.incrementAndGet();
                        return false;
                    })
                    .build();
            listener.register();

            server.addPlayer("Player1");
            server.addPlayer("Player2");

            // Assert
            assertThat(handledCount.get()).isEqualTo(2);
        }

        @Test
        @DisplayName("装箱 Boolean 过滤结果应该与基本类型行为一致")
        void shouldTreatBoxedBooleanFilterResultsLikePrimitivesViaBuild() {
            // Arrange
            AtomicInteger handledCount = new AtomicInteger(0);

            // Act - filter explicitly returns boxed Boolean.TRUE / Boolean.FALSE
            TempListener listener = TempListener.common(PlayerJoinEvent.class)
                    .filter(event -> event.getPlayer().getName().equals("BoxedAccepted")
                            ? Boolean.TRUE : Boolean.FALSE)
                    .eventHandler(event -> {
                        handledCount.incrementAndGet();
                        return false;
                    })
                    .build();
            listener.register();

            server.addPlayer("BoxedRejected");
            server.addPlayer("BoxedAccepted");

            // Assert
            assertThat(handledCount.get()).isEqualTo(1);
        }

        @Test
        @DisplayName("过滤器返回 null 时应该丢弃事件且不向外传播拆箱异常")
        void shouldDropEventWhenFilterReturnsNullViaBuild() {
            // Arrange
            AtomicInteger handledCount = new AtomicInteger(0);

            // Act - Function<E, Boolean> permits a null return
            TempListener listener = TempListener.common(PlayerJoinEvent.class)
                    .filter(event -> null)
                    .eventHandler(event -> {
                        handledCount.incrementAndGet();
                        return false;
                    })
                    .build();
            listener.register();

            // Assert - firing the event must not throw an unboxing NullPointerException,
            // and a null filter result is treated as non-matching (event dropped)
            assertThatCode(() -> server.addPlayer("NullFilterResult")).doesNotThrowAnyException();
            assertThat(handledCount.get()).isZero();
        }

        @Test
        @DisplayName("同优先级的多个监听器都应该收到匹配事件")
        void shouldDeliverToAllListenersAtSamePriorityViaBuild() {
            // Arrange
            AtomicInteger firstHandled = new AtomicInteger(0);
            AtomicInteger secondHandled = new AtomicInteger(0);

            // Act - two independently built listeners, same event class, same (default) priority
            TempListener first = TempListener.common(PlayerJoinEvent.class)
                    .filter(event -> true)
                    .eventHandler(event -> {
                        firstHandled.incrementAndGet();
                        return false;
                    })
                    .build();
            TempListener second = TempListener.common(PlayerJoinEvent.class)
                    .filter(event -> true)
                    .eventHandler(event -> {
                        secondHandled.incrementAndGet();
                        return false;
                    })
                    .build();
            first.register();
            second.register();

            server.addPlayer("SharedPriorityPlayer");

            // Assert - both receive the matching event; relative order is Bukkit's own and
            // is not asserted here.
            assertThat(firstHandled.get()).isEqualTo(1);
            assertThat(secondHandled.get()).isEqualTo(1);
        }

        @Test
        @DisplayName("重复调用 register() 不应该重复处理同一事件")
        void shouldNotDeliverTwiceWhenRegisteredTwiceViaBuild() {
            // Arrange
            AtomicInteger handledCount = new AtomicInteger(0);

            // Act
            TempListener listener = TempListener.common(PlayerJoinEvent.class)
                    .filter(event -> true)
                    .eventHandler(event -> {
                        handledCount.incrementAndGet();
                        return false;
                    })
                    .build();
            listener.register();
            listener.register();

            server.addPlayer("DoubleRegisteredPlayer");

            // Assert
            assertThat(handledCount.get()).isEqualTo(1);
        }

        @Test
        @DisplayName("listen 方法应该注册并触发事件")
        void listenShouldRegisterAndTrigger() {
            // Arrange
            AtomicBoolean eventHandled = new AtomicBoolean(false);

            // Act
            TempListener.common(PlayerJoinEvent.class)
                    .listen(event -> {
                        eventHandled.set(true);
                        return true; // 返回 true 会自动注销
                    });

            // 触发事件
            server.addPlayer("TestPlayer");

            // Assert
            assertThat(eventHandled.get()).isTrue();
        }

        @Test
        @DisplayName("过滤器返回 false 时不应该处理事件")
        void shouldNotHandleWhenFilterReturnsFalse() {
            // Arrange
            AtomicBoolean eventHandled = new AtomicBoolean(false);

            // Act
            TempListener.common(PlayerJoinEvent.class)
                    .filter(event -> event.getPlayer().getName().equals("SpecificPlayer"))
                    .listen(event -> {
                        eventHandled.set(true);
                        return true;
                    });

            // 触发事件 - 玩家名不匹配
            server.addPlayer("OtherPlayer");

            // Assert
            assertThat(eventHandled.get()).isFalse();
        }

        @Test
        @DisplayName("过滤器返回 true 时应该处理事件")
        void shouldHandleWhenFilterReturnsTrue() {
            // Arrange
            AtomicBoolean eventHandled = new AtomicBoolean(false);

            // Act
            TempListener.common(PlayerJoinEvent.class)
                    .filter(event -> event.getPlayer().getName().equals("TargetPlayer"))
                    .listen(event -> {
                        eventHandled.set(true);
                        return true;
                    });

            // 触发事件 - 玩家名匹配
            server.addPlayer("TargetPlayer");

            // Assert
            assertThat(eventHandled.get()).isTrue();
        }

        @Test
        @DisplayName("handler 返回 false 时监听器应该保持注册")
        void shouldKeepListenerWhenHandlerReturnsFalse() {
            // Arrange
            AtomicInteger eventCount = new AtomicInteger(0);

            // Act
            TempListener.common(PlayerJoinEvent.class)
                    .listen(event -> {
                        eventCount.incrementAndGet();
                        return false; // 不注销
                    });

            // 触发多个事件
            server.addPlayer("Player1");
            server.addPlayer("Player2");

            // Assert
            assertThat(eventCount.get()).isEqualTo(2);
        }

        @Test
        @DisplayName("handler 返回 true 时监听器应该自动注销")
        void shouldUnregisterWhenHandlerReturnsTrue() {
            // Arrange
            AtomicInteger eventCount = new AtomicInteger(0);

            // Act
            TempListener.common(PlayerJoinEvent.class)
                    .listen(event -> {
                        eventCount.incrementAndGet();
                        return true; // 注销
                    });

            // 触发多个事件
            server.addPlayer("Player1");
            server.addPlayer("Player2");

            // Assert - 只处理第一个事件
            assertThat(eventCount.get()).isEqualTo(1);
        }

        @Test
        @DisplayName("SILENT-13: 一次 build() 调用产生的实例应该同时具备过滤和注销能力")
        void sameInstanceShouldFilterAndUnregister() {
            // Arrange - ONE construction call, ONE instance, used for every assertion below.
            AtomicInteger handledCount = new AtomicInteger(0);
            TempListener listener = TempListener.common(PlayerJoinEvent.class)
                    .filter(event -> event.getPlayer().getName().equals("Accepted"))
                    .eventHandler(event -> {
                        handledCount.incrementAndGet();
                        return false;
                    })
                    .build();

            // Act + Assert - capability 1: the filter drops a non-matching event
            listener.register();
            server.addPlayer("Rejected");
            assertThat(handledCount.get()).isZero();

            // Act + Assert - capability 2 (same instance): the filter delivers a matching event
            server.addPlayer("Accepted");
            assertThat(handledCount.get()).isEqualTo(1);

            // Act + Assert - capability 3 (same instance): unregister() stops further delivery
            listener.unregister();
            server.addPlayer("Accepted");
            assertThat(handledCount.get()).isEqualTo(1);
        }

        @Test
        @DisplayName("缺少 eventHandler 时 register() 应该给出明确报错而不是裸 NPE")
        void registerWithoutEventHandlerShouldFailWithMessage() {
            // Arrange - the builder always has an eventClass (constructor parameter), so the
            // only never-set element reachable through the builder is eventHandler.
            TempListener listener = TempListener.common(PlayerJoinEvent.class).build();

            // Act + Assert
            assertThatThrownBy(listener::register)
                    .isNotInstanceOf(NullPointerException.class)
                    .hasMessageContaining("eventHandler");
        }
    }

    @Nested
    @DisplayName("TempListener.unregister 测试")
    class UnregisterTests {

        @Test
        @DisplayName("手动注销监听器后不应该再处理事件")
        void shouldNotHandleAfterUnregister() {
            // Arrange
            AtomicInteger eventCount = new AtomicInteger(0);
            TempListener listener = TempListener.common(PlayerJoinEvent.class)
                    .eventHandler(event -> {
                        eventCount.incrementAndGet();
                        return false;
                    })
                    .build();

            // Act
            listener.register();
            server.addPlayer("Player1");
            listener.unregister();
            server.addPlayer("Player2");

            // Assert
            assertThat(eventCount.get()).isEqualTo(1);
        }

        @Test
        @DisplayName("重复调用 unregister() 应该是无操作且不抛出异常")
        void unregisterTwiceShouldBeNoOp() {
            // Arrange
            AtomicInteger eventCount = new AtomicInteger(0);
            TempListener listener = TempListener.common(PlayerJoinEvent.class)
                    .eventHandler(event -> {
                        eventCount.incrementAndGet();
                        return false;
                    })
                    .build();
            listener.register();

            // Act + Assert
            assertThatCode(() -> {
                listener.unregister();
                listener.unregister();
            }).doesNotThrowAnyException();

            server.addPlayer("AfterDoubleUnregister");
            assertThat(eventCount.get()).isZero();
        }

        @Test
        @DisplayName("从未注册过的监听器调用 unregister() 不应该抛出异常")
        void unregisterNeverRegisteredShouldNotThrow() {
            // Arrange
            TempListener listener = TempListener.common(PlayerJoinEvent.class)
                    .eventHandler(event -> false)
                    .build();

            // Act + Assert
            assertThatCode(listener::unregister).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("注销一个监听器不应该影响同事件类型的另一个监听器")
        void unregisterOneShouldNotAffectAnother() {
            // Arrange
            AtomicInteger firstHandled = new AtomicInteger(0);
            AtomicInteger secondHandled = new AtomicInteger(0);
            TempListener first = TempListener.common(PlayerJoinEvent.class)
                    .eventHandler(event -> {
                        firstHandled.incrementAndGet();
                        return false;
                    })
                    .build();
            TempListener second = TempListener.common(PlayerJoinEvent.class)
                    .eventHandler(event -> {
                        secondHandled.incrementAndGet();
                        return false;
                    })
                    .build();
            first.register();
            second.register();

            // Act
            first.unregister();
            server.addPlayer("StillListening");

            // Assert - unregistering the first is scoped to that instance
            assertThat(firstHandled.get()).isZero();
            assertThat(secondHandled.get()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("SimpleTempListener 直接测试")
    class SimpleTempListenerTests {

        @Test
        @DisplayName("四参数构造函数应该正确设置")
        void fourArgsConstructorShouldSetCorrectly() {
            // Arrange
            TempEventHandler<PlayerJoinEvent> handler = event -> false;

            // Act
            SimpleTempListener<PlayerJoinEvent> listener = new SimpleTempListener<>(
                    PlayerJoinEvent.class, EventPriority.HIGHEST, handler, event -> true);

            // Assert
            assertThat(listener.getEventClass()).isEqualTo(PlayerJoinEvent.class);
            assertThat(listener.getEventHandler()).isEqualTo(handler);
            assertThat(listener.getPriority()).isEqualTo(EventPriority.HIGHEST);
            assertThat(listener.getFilter()).isNotNull();
        }

        @Test
        @DisplayName("setter 方法应该正确工作")
        void settersShouldWork() {
            // Arrange
            SimpleTempListener<PlayerJoinEvent> listener = new SimpleTempListener<>(
                    null, EventPriority.NORMAL, null, null);
            TempEventHandler<PlayerJoinEvent> handler = event -> false;

            // Act
            listener.setEventClass(PlayerJoinEvent.class);
            listener.setEventHandler(handler);
            listener.setPriority(EventPriority.LOW);
            listener.setFilter(event -> true);

            // Assert
            assertThat(listener.getEventClass()).isEqualTo(PlayerJoinEvent.class);
            assertThat(listener.getEventHandler()).isEqualTo(handler);
            assertThat(listener.getPriority()).isEqualTo(EventPriority.LOW);
            assertThat(listener.getFilter()).isNotNull();
        }
    }

    @Nested
    @DisplayName("多事件类型测试")
    class MultipleEventTypesTests {

        @Test
        @DisplayName("应该支持不同事件类型的监听器")
        void shouldSupportDifferentEventTypes() {
            // Arrange
            AtomicBoolean joinHandled = new AtomicBoolean(false);
            AtomicBoolean quitHandled = new AtomicBoolean(false);

            // Act - 注册两种事件监听器
            TempListener.common(PlayerJoinEvent.class)
                    .listen(event -> {
                        joinHandled.set(true);
                        return true;
                    });

            TempListener.common(PlayerQuitEvent.class)
                    .listen(event -> {
                        quitHandled.set(true);
                        return true;
                    });

            // 触发事件
            PlayerMock player = server.addPlayer("TestPlayer");
            player.disconnect();

            // Assert
            assertThat(joinHandled.get()).isTrue();
            assertThat(quitHandled.get()).isTrue();
        }
    }
}
