package org.example.ultitools.demo;

import org.bukkit.command.CommandSender;

interface GreetingActions {
    void greet(CommandSender sender, String recipient);

    String recordGreeting(String recipient);
}
