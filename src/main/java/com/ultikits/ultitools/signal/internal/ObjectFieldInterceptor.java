package com.ultikits.ultitools.signal.internal;

import com.ultikits.ultitools.aop.MethodInterceptor;
import com.ultikits.ultitools.aop.MethodInvocation;

/**
 * Dispatches intercepted proxy calls to the observer registered for that proxy instance.
 *
 * <p>Proxy classes are shared by all instances of one target type, so the interceptor itself is
 * stateless; the instance-specific observer is looked up by identity.
 */
final class ObjectFieldInterceptor implements MethodInterceptor {

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        ObjectFieldObserver observer = ObjectFieldRegistry.find(invocation.getTarget());
        if (observer == null || !observer.isActive()) {
            return invocation.proceed();
        }
        return observer.intercept(invocation);
    }
}
