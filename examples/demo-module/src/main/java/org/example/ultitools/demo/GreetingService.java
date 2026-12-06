package org.example.ultitools.demo;

import org.bukkit.command.CommandSender;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;

@Service
public final class GreetingService implements GreetingActions {
    @Autowired
    private DemoModule module;
    @Autowired
    private DemoConfig config;
    @Autowired
    private Messages messages;

    private int heartbeatCount;

    public String greeting() {
        return config.greeting();
    }

    @Override
    public void greet(CommandSender sender, String recipient) {
        messages.sendPath(sender, "greeting.text",
                Arg.string("greeting", greeting()), Arg.string("recipient", recipient));
    }

    @Override
    public String recordGreeting(String recipient) {
        var record = new GreetingRecord(recipient);
        module.getDataOperator(GreetingRecord.class).insert(record);
        return record.getId();
    }

    @Scheduled(delay = 5, period = 10)
    public void heartbeat() {
        heartbeatCount++;
    }

    public int heartbeatCount() {
        return heartbeatCount;
    }
}
