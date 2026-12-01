package org.example.ultitools.demo;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.Range;

@ConfigEntity("config/notice.yml")
public final class NoticeConfig extends AbstractConfigEntity {
    @ConfigEntry(path = "reminder.seconds", comment = "{config.seconds}")
    private int seconds = 300;

    @ConfigEntry(path = "notice.title", comment = "{config.title}")
    private String title = "Server notice";

    @ConfigEntry(path = "notice.text", comment = "{config.text}")
    private String text = "Be kind.\n\nHave fun.";

    @ConfigEntry(path = "delivery.repeat", comment = "{config.repeat}")
    @Range(min = 1, max = 5)
    private int repeat = 1;

    public NoticeConfig(String configFilePath) {
        super(configFilePath);
    }

    public int seconds() { return seconds; }
    public String title() { return title; }
    public String text() { return text; }
    public int repeat() { return repeat; }
}
