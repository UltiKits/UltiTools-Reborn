package com.ultikits.ultitools.testkit.doubles;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.text.Messages;

import fixture.inprocess.FixtureModule;

/** The message contract on the instance a running framework injects. */
@UltiToolsTest(FixtureModule.class)
class FrameworkMessagesTest extends AbstractMessagesContract {
    @Autowired private Messages injected;

    @Override
    Messages messages() {
        return injected;
    }
}
