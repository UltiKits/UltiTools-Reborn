package com.ultikits.ultitools.testkit.doubles;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.inprocess.FixtureModule;
import fixture.inprocess.FixtureNote;

/** The data contract on the real store of a running framework. */
@UltiToolsTest(FixtureModule.class)
class FrameworkDataOperatorTest extends AbstractDataOperatorContract {
    @Autowired private FixtureModule module;

    @Override
    DataOperator<FixtureNote> operator() {
        return module.getDataOperator(FixtureNote.class);
    }
}
