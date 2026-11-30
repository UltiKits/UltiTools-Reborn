package fixture.inprocess;

import com.ultikits.ultitools.annotations.ConditionalOnConfig;
import com.ultikits.ultitools.annotations.Service;

@Service
@ConditionalOnConfig(value = "config/test-options.yml", path = "features.greeting")
public class OptionalGreeting {
}
