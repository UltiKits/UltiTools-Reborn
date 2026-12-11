package com.ultikits.testfixtures.firstassembly.autowarning;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.annotations.UltiToolsModule;

public class AutoRegistrationFixtureModule extends UltiToolsPlugin {

    @Override
    public boolean registerSelf() {
        return true;
    }

    @UltiToolsModule
    public static class Standard extends AutoRegistrationFixtureModule { }

    @EnableAutoRegister
    public static class Direct extends AutoRegistrationFixtureModule { }

    @ComposedAutoRegister
    public static class Composed extends AutoRegistrationFixtureModule { }

    @EnableAutoRegister(cmdExecutor = false, eventListener = false, config = false)
    public static class Manual extends AutoRegistrationFixtureModule { }

    public static class Inherited extends Manual { }

    @Retention(RetentionPolicy.RUNTIME)
    @EnableAutoRegister
    public @interface ComposedAutoRegister { }
}
