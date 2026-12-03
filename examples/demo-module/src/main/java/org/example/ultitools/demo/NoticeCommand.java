package org.example.ultitools.demo;

import org.bukkit.command.CommandSender;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.text.Messages;

@CmdExecutor(alias = "dnotice", description = "Read the current server notice")
@CmdTarget(CmdTarget.CmdTargetType.BOTH)
public final class NoticeCommand extends BaseCommandExecutor {
    @Autowired
    private NoticeService notices;

    @Autowired
    private Messages messages;

    @CmdMapping(format = "")
    public void readNotice(@CmdSender CommandSender sender) {
        notices.show(sender);
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        messages.send(sender, messages.key("notice.help"));
    }
}
