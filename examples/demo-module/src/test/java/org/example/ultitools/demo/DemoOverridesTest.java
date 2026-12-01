package org.example.ultitools.demo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.beans.BeanOverrides;
import com.ultikits.ultitools.testkit.beans.ConfigureTestBeans;

@UltiToolsTest(DemoModule.class)
class DemoOverridesTest {
    // The test initializes its stand-in. This one has no module or messages, so we only call heartbeat().
    // For commands or players, replace a bean you can fully initialize or supply a stand-in for an interface.
    private static final GreetingService STAND_IN = new GreetingService();

    @Autowired
    private GreetingService greetings;

    @ConfigureTestBeans
    static void replaceGreetingService(BeanOverrides beans) {
        beans.replace(DemoModule.class, GreetingService.class, STAND_IN);
    }

    @Test
    void heartbeatReachesTheReplacementService() {
        assertThat(greetings).isSameAs(STAND_IN);
        int before = STAND_IN.heartbeatCount();
        greetings.heartbeat();
        assertThat(STAND_IN.heartbeatCount()).isEqualTo(before + 1);
    }
}
