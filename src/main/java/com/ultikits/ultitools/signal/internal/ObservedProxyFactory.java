package com.ultikits.ultitools.signal.internal;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.ultikits.ultitools.aop.AopEligibility;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.utils.ReflectionUtil;

/**
 * Generates and caches the ByteBuddy subclass used for one object-value type.
 *
 * <p>The generated class is created by the same {@link ProxyFactory} the AOP layer uses, so it
 * inherits the proven cross-class-loader trampoline, private-lookup and {@code @ProxyOf} behavior.
 * Only methods that a subclass can actually override are intercepted; object protocol methods are
 * left alone.
 */
final class ObservedProxyFactory {

    private static final ClassValue<List<Method>> METHODS = new ClassValue<>() {
        @Override
        protected List<Method> computeValue(Class<?> type) {
            List<Method> methods = new ArrayList<>();
            for (Method method : ReflectionUtil.getAllMethods(type)) {
                if (isObjectProtocol(method) || !AopEligibility.isProxyable(method, type)) {
                    continue;
                }
                methods.add(method);
            }
            return List.copyOf(methods);
        }
    };

    private static final ClassValue<Class<?>> PROXY_CLASSES = new ClassValue<>() {
        @Override
        protected Class<?> computeValue(Class<?> type) {
            Set<Method> methods = new LinkedHashSet<>(METHODS.get(type));
            return new ProxyFactory(List.of(new ObjectFieldInterceptor()))
                    .createProxyClass(type, methods);
        }
    };

    private ObservedProxyFactory() {
    }

    static boolean hasInterceptableMethods(Class<?> type) {
        return !METHODS.get(type).isEmpty();
    }

    static Class<?> proxyClass(Class<?> type) {
        return PROXY_CLASSES.get(type);
    }

    private static boolean isObjectProtocol(Method method) {
        String name = method.getName();
        return name.equals("equals") || name.equals("hashCode") || name.equals("toString");
    }
}
