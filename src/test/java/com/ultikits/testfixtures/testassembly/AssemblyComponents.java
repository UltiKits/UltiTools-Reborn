package com.ultikits.testfixtures.testassembly;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.command.CommandSender;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.ConditionalOnConfig;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;

public final class AssemblyComponents {
    public static final List<String> EVENTS = new ArrayList<>();

    private AssemblyComponents() {}

    @FunctionalInterface
    public interface TextProvider {
        String text();
    }

    @FunctionalInterface
    public interface Greeting extends TextProvider {}

    @FunctionalInterface
    public interface Phrase extends TextProvider {}

    @Service
    public static class DefaultGreeting implements Greeting {
        public DefaultGreeting() {
            EVENTS.add("construct greeting");
        }

        @Override
        public String text() {
            return "real";
        }
    }

    @Service
    @ConditionalOnConfig(value = "config/flags.yml", path = "greeting")
    public static class DisabledGreeting implements Greeting {
        @Override
        public String text() {
            return "disabled";
        }
    }

    @Configuration
    public static class AssemblyConfig {
        @Autowired private Greeting greeting;

        @PostConstruct
        public void initialized() {
            EVENTS.add("config: " + greeting.text());
        }

        @Bean(name = {"fixturePhrase", "fixturePhraseAlias"})
        public Phrase phrase() {
            EVENTS.add("run factory");
            return () -> "factory";
        }
    }

    @Service
    public static class AssemblyService {
        private final Greeting constructorGreeting;
        @Autowired private Greeting fieldGreeting;
        @Autowired private Phrase phrase;

        public AssemblyService(Greeting greeting) {
            this.constructorGreeting = greeting;
            EVENTS.add("service constructor: " + greeting.text());
        }

        @PostConstruct
        public void initialized() {
            EVENTS.add("service initialized: " + output());
        }

        public String output() {
            return (constructorGreeting == fieldGreeting ? "same" : "different") + ":"
                    + constructorGreeting.text() + ":" + fieldGreeting.text() + ":" + phrase.text();
        }
    }

    @CmdExecutor(alias = "assemblyfixture")
    public static class AssemblyCommand extends BaseCommandExecutor {
        private final AssemblyService service;
        @Autowired private Greeting greeting;

        public AssemblyCommand(AssemblyService service) {
            this.service = service;
        }

        @Override
        protected void handleHelp(CommandSender sender) {
            sender.sendMessage("assemblyfixture show");
        }

        @CmdMapping(format = "show")
        public void show(CommandSender sender) {
            EVENTS.add("dispatch");
            sender.sendMessage(greeting.text() + "|" + service.output());
        }
    }
}
