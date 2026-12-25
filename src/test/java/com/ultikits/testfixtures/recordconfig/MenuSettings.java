package com.ultikits.testfixtures.recordconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.NotEmpty;
import com.ultikits.ultitools.annotations.config.OnViolation;
import com.ultikits.ultitools.annotations.config.Range;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/** Records as configuration values (#1852), written the way a third party writes them: public API only. */
@ConfigEntity("menu.yml")
public class MenuSettings extends AbstractConfigEntity {
    /** A single value. */
    @ConfigEntry(comment = "Size and title of the menu.") public Layout layout = new Layout(3, "Menu");
    /** Map values. */
    @ConfigEntry public Map<String, Button> buttons = Map.of("close", new Button("BARRIER", 26, null, List.of()));
    /** List elements. */
    @ConfigEntry public List<Reward> rewards = List.of(new Reward("DIAMOND", 1.0));
    /** A component constraint that falls back to the setting's declared default. */
    @ConfigEntry public Sounds sounds = new Sounds(0.5, "click");

    public MenuSettings() {
        super("menu.yml");
    }

    public record Layout(@Range(min = 1, max = 6) int rows, @NotEmpty String title) { }

    /** {@code permission} and {@code lore} show an optional key and a list inside a record; {@code click} nests a record. */
    public record Button(String item, @Range(min = 0, max = 53) int position, @Nullable String permission,
                         @ConfigEntry(path = "click-actions") List<Action> click) { }

    /** Nested in a list of {@link Button}. The constructor's own check refuses the button that holds the action. */
    public record Action(Kind kind, String argument) {
        public Action {
            if (kind == Kind.COMMAND && argument.startsWith("/")) {
                throw new IllegalArgumentException("write the command without the leading slash");
            }
        }
    }

    public enum Kind { COMMAND, MESSAGE }

    public record Reward(String item, double chance) { }

    public record Sounds(@Range(min = 0, max = 1, onViolation = OnViolation.USE_DEFAULT) double volume, String open) { }
}
