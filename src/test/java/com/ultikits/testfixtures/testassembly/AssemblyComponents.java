package com.ultikits.testfixtures.testassembly;

import static com.ultikits.testfixtures.AssemblyFixtureSupport.EVENTS;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.bukkit.command.CommandSender;

import com.ultikits.testfixtures.AssemblyFixtureSupport.CacheProbe;
import com.ultikits.testfixtures.AssemblyFixtureSupport.Greeting;
import com.ultikits.testfixtures.AssemblyFixtureSupport.GreetingEvent;
import com.ultikits.testfixtures.AssemblyFixtureSupport.Phrase;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.ConditionalOnConfig;
import com.ultikits.ultitools.annotations.ModuleEventHandler;
import com.ultikits.ultitools.annotations.PlayerCache;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.text.internal.TextEngine;

public final class AssemblyComponents {
    private AssemblyComponents() {}

    public static List<Class<?>> moduleClasses() {
        return List.of(AssemblyComponents.class, DefaultGreeting.class, DisabledGreeting.class,
                AssemblyConfig.class, AssemblyService.class, AssemblyCommand.class);
    }

    @Service
    public static class DefaultGreeting implements Greeting, CacheProbe {
        @Autowired private TextEngine engine;
        @PlayerCache private final Set<UUID> cachedPlayers = new HashSet<>();

        @Override
        public Set<UUID> cachedPlayers() {
            return cachedPlayers;
        }

        public DefaultGreeting() {
            EVENTS.add("construct greeting");
        }

        @PostConstruct
        public void initializeGreeting() {
            EVENTS.add("initialize greeting");
        }

        @Scheduled(delay = 1)
        public void tick() {
            EVENTS.add("tick greeting");
        }

        @ModuleEventHandler
        public void onGreeting(GreetingEvent event) {
            EVENTS.add("event greeting");
        }

        @PreDestroy
        public void destroyGreeting() {
            cachedPlayers.clear();
            EVENTS.add("destroy greeting");
        }

        public boolean isAutowired() {
            return engine != null;
        }

        @Override
        public String text() {
            return "real";
        }
    }

    public static class StandInGreeting extends DefaultGreeting {
        @Override
        public String text() {
            return isAutowired() ? "unexpected autowiring" : "subclass stand-in";
        }
    }

    @Service
    public static class ConcreteGreetingConsumer {
        public ConcreteGreetingConsumer(DefaultGreeting greeting) {
            Objects.requireNonNull(greeting);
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
