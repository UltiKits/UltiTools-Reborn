package org.example.ultitools.demo;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;

@Service
public final class NoticeService {
    @Autowired
    private NoticeConfig config;
    @Autowired
    private Messages messages;

    public void show(CommandSender sender) {
        messages.sendPath(sender, "notice.title", Arg.string("title", config.title()));
        messages.sendPath(sender, "notice.body", Arg.string("body", config.text()));
    }

    @Scheduled(config = NoticeConfig.class, delayKey = "reminder.seconds", periodKey = "reminder.seconds")
    public void remind() {
        int repeat = config.repeat();
        for (var player : Bukkit.getOnlinePlayers()) {
            for (int i = 0; i < repeat; i++) {
                show(player);
            }
        }
    }
}
