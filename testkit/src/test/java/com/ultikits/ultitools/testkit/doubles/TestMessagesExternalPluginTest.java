package com.ultikits.ultitools.testkit.doubles;

import org.junit.jupiter.api.AfterEach;

import com.ultikits.ultitools.text.Messages;

import fixture.external.ExternalFixturePlugin;

/** The message contract on an external plugin's files, found through its {@code paper-plugin.yml}. */
class TestMessagesExternalPluginTest extends AbstractMessagesContract {
    private final TestMessages texts = TestMessages.of(ExternalFixturePlugin.class);

    @Override
    Messages messages() {
        return texts.messages();
    }

    @Override
    String namespace() {
        return "kitexternalfixture";
    }

    @AfterEach
    void close() {
        texts.close();
    }
}
