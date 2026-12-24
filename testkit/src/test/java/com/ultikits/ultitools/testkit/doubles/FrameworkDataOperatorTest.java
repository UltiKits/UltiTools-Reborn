package com.ultikits.ultitools.testkit.doubles;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.inprocess.FixtureModule;

/** The data contract on the real store of a running framework. */
@UltiToolsTest(FixtureModule.class)
class FrameworkDataOperatorTest extends AbstractDataOperatorContract {
    @Autowired private FixtureModule module;

    @Override
    <T extends BaseDataEntity<String>> DataOperator<T> operator(Class<T> entity) {
        return module.getDataOperator(entity);
    }
}
