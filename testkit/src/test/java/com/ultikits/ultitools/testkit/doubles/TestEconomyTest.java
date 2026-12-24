package com.ultikits.ultitools.testkit.doubles;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockbukkit.mockbukkit.MockBukkit;

/** The economy contract on a bare MockBukkit server. */
class TestEconomyTest extends AbstractEconomyContract {
    @Override
    @BeforeEach
    void installEconomy() {
        useServer(MockBukkit.mock());
        super.installEconomy();
    }

    @AfterEach
    void unmock() {
        MockBukkit.unmock();
    }
}
