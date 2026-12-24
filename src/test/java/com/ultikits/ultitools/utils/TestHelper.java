package com.ultikits.ultitools.utils;

import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Consumer;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.Mockito;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.handler.ServerLogRedaction;
import com.ultikits.ultitools.manager.EarlyLogCapture;
import com.ultikits.ultitools.manager.LogStreamManager;

@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Test helper requires reflection for mocking
public class TestHelper {

    /** Isolates framework capture and restores the exact singleton the class borrowed. */
    public static final class UltiToolsStateExtension implements BeforeAllCallback, AfterAllCallback {
        private static final ExtensionContext.Namespace NAMESPACE =
                ExtensionContext.Namespace.create(UltiToolsStateExtension.class);

        @Override
        public void beforeAll(ExtensionContext context) throws ReflectiveOperationException {
            resetCapture();
            UltiTools previous = (UltiTools) instanceField().get(null);
            context.getStore(NAMESPACE).put(context.getUniqueId(), new InstanceSnapshot(previous));
        }

        @Override
        public void afterAll(ExtensionContext context) throws ReflectiveOperationException {
            resetCapture();
            InstanceSnapshot previous = context.getStore(NAMESPACE).remove(context.getUniqueId(), InstanceSnapshot.class);
            if (previous != null) {
                instanceField().set(null, previous.plugin());
            }
        }

        private static void resetCapture() {
            EarlyLogCapture.release();
            LogStreamManager.reset();
            ServerLogRedaction.uninstall();
        }

        private record InstanceSnapshot(UltiTools plugin) { }
    }

    private static Field instanceField() throws ReflectiveOperationException {
        Field instanceField = UltiTools.class.getDeclaredField("ultiTools");
        instanceField.setAccessible(true);
        return instanceField;
    }

    /**
     * Publishes a mock whose bundled {@code env.yml} names {@code version}, so the real
     * {@link UltiTools#getPluginVersion()} derives the API level a release of that version has.
     *
     * @param version       the framework version
     * @param extraStubbing further stubbing before publication, or {@code null}
     * @return the published mock
     */
    public static UltiTools mockUltiToolsVersion(String version, Consumer<UltiTools> extraStubbing) {
        return mockUltiToolsInstance(mock -> {
            try {
                Method textResource = JavaPlugin.class.getDeclaredMethod("getTextResource", String.class);
                textResource.setAccessible(true);
                Mockito.when(textResource.invoke(mock, "env.yml"))
                        .thenAnswer(call -> new StringReader("version: " + version));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot stub env.yml", e);
            }
            if (extraStubbing != null) {
                extraStubbing.accept(mock);
            }
        });
    }

    /**
     * 创建一个 UltiTools mock 并把它装进静态单例字段。
     * Test classes calling this helper register {@link UltiToolsStateExtension} to restore it.
     *
     * @return 已经发布出去的 mock，方便调用方继续 verify
     */
    public static UltiTools mockUltiToolsInstance() {
        return mockUltiToolsInstance(null);
    }

    /**
     * 同上，但允许调用方在 mock 被发布到静态字段**之前**补充自己的打桩。
     *
     * <p>为什么必须提供这个回调，而不是让调用方拿到返回值之后再打桩：
     * {@code UltiTools.ultiTools} 是全局静态字段，写进去的瞬间整个 JVM 里所有还活着的
     * 线程（泄漏的调度线程、挂在 root logger 上的 handler、Bukkit 调度器……）都能通过
     * {@code UltiTools.getInstance()} 拿到它并开始调用。而 Mockito 的
     * {@code InvocationContainerImpl.invocationForStubbing} 是 per-mock 的共享可变字段，
     * 既不是 volatile 也没有加锁：只要在 {@code when(...)} 和 {@code thenReturn(...)}
     * 之间有别的线程调了这个 mock 一次，answer 就会被绑到那次调用上去。
     *
     * <p>后果就是把 {@code isEnabled()} 的 {@code true} 挂到了 {@code getLogger()} 上，
     * 之后再调 {@code getLogger()} 就抛
     * {@code ClassCastException: Boolean cannot be cast to Logger}，
     * 堆栈还指在 {@code JavaPlugin.getLogger} 上（inline mock maker 织入的 checkcast
     * 沿用了原方法的行号），看着像 Bukkit 出了问题。见 issue #250。
     *
     * <p>所以规矩是：<b>先打完所有的桩，最后一步才发布</b>。不要先发布再补桩。
     *
     * @param extraStubbing 发布前执行的额外打桩，可为 null
     * @return 已经发布出去的 mock
     */
    public static UltiTools mockUltiToolsInstance(Consumer<UltiTools> extraStubbing) {
        try {
            UltiTools mock = Mockito.mock(UltiTools.class);

            // ---- 以下全部发生在 mock 被发布之前，此时没有任何别的线程能拿到它 ----

            // Mock getServer()
            Mockito.lenient().when(mock.getServer()).thenAnswer(invocation -> org.bukkit.Bukkit.getServer());

            // Mock isEnabled()
            Mockito.lenient().when(mock.isEnabled()).thenReturn(true);

            // Mock getLogger(): framework code logs through this instance, and a null logger turns a
            // recoverable config problem into a NullPointerException in whichever test class runs next.
            Mockito.lenient().when(mock.getLogger()).thenReturn(Mockito.mock(java.util.logging.Logger.class));

            // Mock getPluginLoader()
            org.bukkit.plugin.PluginLoader pluginLoader = Mockito.mock(org.bukkit.plugin.PluginLoader.class);
            Mockito.lenient().when(mock.getPluginLoader()).thenReturn(pluginLoader);

            if (extraStubbing != null) {
                extraStubbing.accept(mock);
            }

            // ---- 发布。这一步必须是最后一步 ----
            instanceField().set(null, mock);

            return mock;
        } catch (Exception e) {
            // If mocking final class fails, we might need another approach,
            // but let's try this first.
            // If it fails, it will throw an exception and fail the test, which is what we want.
            throw new IllegalStateException("Failed to mock UltiTools instance", e);
        }
    }
}
