package org.example.ultitools.demo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.beans.BeanOverrides;
import com.ultikits.ultitools.testkit.beans.ConfigureTestBeans;
import com.ultikits.ultitools.testkit.config.ConfigOverride;

@UltiToolsTest(value = DemoModule.class, config = @ConfigOverride(
        module = DemoModule.class, entity = DemoConfig.class, key = "greeting", value = "Howdy"))
class DemoOverridesTest {
    private static final GreetingService STAND_IN = new GreetingService();

    @Autowired
    private GreetingService greetings;
    @Autowired
    private DemoModule module;

    @ConfigureTestBeans
    static void replaceGreetingService(BeanOverrides beans) {
        beans.replace(DemoModule.class, GreetingService.class, STAND_IN);
    }

    @Test
    void heartbeatReachesTheReplacementService() {
        int before = STAND_IN.heartbeatCount();
        greetings.heartbeat();
        assertThat(STAND_IN.heartbeatCount()).isEqualTo(before + 1);
    }

    @Test
    void moduleReadsTheOverriddenGreeting() {
        assertThat(module.getConfig(DemoConfig.class).greeting()).isEqualTo("Howdy");
    }
}
