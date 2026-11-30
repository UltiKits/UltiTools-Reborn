package org.example.ultitools.demo;

import java.util.UUID;

import org.bukkit.command.CommandSender;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;

@Service
public final class GreetingService {
    @Autowired
    private DemoModule module;
    @Autowired
    private Messages messages;

    private int heartbeatCount;

    public String greeting() {
        return module.getConfig(DemoConfig.class).greeting();
    }

    public void greet(CommandSender sender, String recipient) {
        messages.send(sender, messages.key("greeting.text"),
                Arg.string("greeting", greeting()), Arg.string("recipient", recipient));
    }

    public void showHelp(CommandSender sender) {
        messages.send(sender, messages.key("greeting.help"));
    }

    public String recordGreeting(String recipient) {
        var record = new GreetingRecord(recipient);
        record.setId(UUID.randomUUID().toString());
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
