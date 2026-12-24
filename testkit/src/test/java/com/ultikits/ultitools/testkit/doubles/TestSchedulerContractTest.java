package com.ultikits.ultitools.testkit.doubles;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.entity.Entity;

import com.ultikits.ultitools.scheduling.AbstractSchedulerContractTest;
import com.ultikits.ultitools.scheduling.Scheduler;

/** Runs the framework's own scheduler contract, from the framework's test sources, against the double. */
class TestSchedulerContractTest extends AbstractSchedulerContractTest {
    @Override
    protected Fixture createFixture() {
        List<LogRecord> warnings = new CopyOnWriteArrayList<>();
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { warnings.add(record); }
            @Override public void flush() { /* Memory only. */ }
            @Override public void close() { /* No owned resources. */ }
        });
        var time = new TestScheduler(logger);
        Map<String, Scheduler> owners = new HashMap<>();
        return new Fixture() {
            @Override public Scheduler scheduler(String owner) { return owners.computeIfAbsent(owner, time.engine::newOwner); }
            @Override public void advanceTicks(long ticks) { time.advanceTicks(ticks); }
            @Override public void elapseAsync(Duration atLeast) { time.advance(atLeast); }
            @Override public void retire(Entity entity) { time.removeEntity(entity); }
            @Override public void unload(String owner) { time.engine.retire(owners.get(owner)); }
            @Override public List<LogRecord> warnings() { return List.copyOf(warnings); }
        };
    }
}
