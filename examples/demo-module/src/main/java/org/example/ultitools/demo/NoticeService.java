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
    private DemoModule module;
    @Autowired
    private Messages messages;

    public void show(CommandSender sender) {
        var notice = module.getConfig(NoticeConfig.class);
        messages.send(sender, messages.key("notice.title"), Arg.string("title", notice.title()));
        messages.send(sender, messages.key("notice.body"), Arg.string("body", notice.text()));
    }

    @Scheduled(config = NoticeConfig.class, delayKey = "reminder.seconds", periodKey = "reminder.seconds")
    public void remind() {
        int repeat = module.getConfig(NoticeConfig.class).repeat();
        for (var player : Bukkit.getOnlinePlayers()) {
            for (int i = 0; i < repeat; i++) {
                show(player);
            }
        }
    }
}
