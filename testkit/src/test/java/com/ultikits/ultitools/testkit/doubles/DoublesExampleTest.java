package com.ultikits.ultitools.testkit.doubles;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.testkit.text.MessageAssertions;
import com.ultikits.ultitools.text.Arg;

import fixture.doubles.NoteShop;
import fixture.inprocess.FixtureModule;
import fixture.inprocess.FixtureNote;

/** Unit-tests an author's service with every double and no running framework. */
class DoublesExampleTest {
    private final TestEconomy economy = new TestEconomy();
    private TestDatabase database;
    private TestMessages texts;
    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        economy.install(server);
        database = new TestDatabase();
        texts = TestMessages.of(FixtureModule.class);
    }

    @AfterEach
    void tearDown() {
        texts.close();
        database.close();
        MockBukkit.unmock();
    }

    @Test
    void aPurchaseTakesTheMoneyStoresTheRowAndTellsThePlayer() {
        assertThat(UltiTools.getInstance()).as("no framework is running").isNull();
        var player = server.addPlayer("Mia");
        economy.setBalance(player, 30);
        var notes = database.operator(FixtureNote.class);
        var shop = new NoteShop(notes, texts.messages());

        assertThat(shop.buy(player, "map", 20)).isTrue();
        assertThat(shop.buy(player, "compass", 20)).isFalse();

        assertThat(economy.balanceOf(player)).isEqualTo(10);
        assertThat(notes.getAll()).extracting(FixtureNote::getLabel).containsExactly("map");
        new MessageAssertions(texts.messages())
                .assertMessage(player, texts.messages().key("greet.hello"), Arg.string("player", "Mia"));
        player.assertNoMoreSaid();
    }
}
