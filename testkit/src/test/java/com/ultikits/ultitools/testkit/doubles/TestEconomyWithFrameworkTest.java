package com.ultikits.ultitools.testkit.doubles;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.inprocess.FixtureModule;

/** The same contract while the framework runs and has wired its own economy bridge. */
@UltiToolsTest(FixtureModule.class)
class TestEconomyWithFrameworkTest extends AbstractEconomyContract {
    private static ServerMock running;

    @BeforeAll
    static void takeServer(ServerMock server) {
        running = server;
    }

    @Override
    @BeforeEach
    void installEconomy() {
        useServer(running);
        super.installEconomy();
    }
}
