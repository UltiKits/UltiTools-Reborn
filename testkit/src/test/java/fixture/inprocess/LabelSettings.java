package fixture.inprocess;

import java.time.Clock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;

/** A configuration class that uses an injected field in a {@code @Bean} method. */
@Configuration
public class LabelSettings {
    private final String source;
    @Autowired
    private Clock clock;

    public LabelSettings() {
        this("module");
    }

    public LabelSettings(String source) {
        this.source = source;
    }

    @Bean
    public Label label() {
        return new Label(source, clock);
    }

    /** What {@link #label()} saw when the container called it. */
    public record Label(String source, Clock clock) {
    }
}
