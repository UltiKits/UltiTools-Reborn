package com.ultikits.ultitools.context;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;

import org.mockito.MockedStatic;

public final class ConditionalRegistrationAssertions {
    private ConditionalRegistrationAssertions() {
        // Test assertions only.
    }

    public static void verifyDiscovery(MockedStatic<ConditionalRegistrationEvaluator> candidates, Class<?> scannedClass,
            Class<?> excludedClass) {
        candidates.verify(() -> ConditionalRegistrationEvaluator.shouldRegisterForOwner(same(scannedClass), any()));
        candidates.verify(() -> ConditionalRegistrationEvaluator.shouldRegisterForOwner(same(excludedClass), any()),
                never());
    }
}
