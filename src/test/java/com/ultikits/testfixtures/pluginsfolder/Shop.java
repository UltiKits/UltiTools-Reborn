package com.ultikits.testfixtures.pluginsfolder;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.annotations.PluginDependency;
import com.ultikits.ultitools.api.ModulePlugin;
import java.util.ArrayList;
import java.util.List;

/** Modules that tests pack into JARs of their own, each with the plugin class that starts it from {@code plugins/}. */
public final class Shop {
    /** What the modules did, as the JVM-wide list every copy of these classes reaches. */
    public static final String EVENTS = "ultitools.test.pluginsfolder";

    private Shop() {
    }

    @SuppressWarnings("unchecked")
    public static List<String> events() {
        return (List<String>) System.getProperties().computeIfAbsent(EVENTS, key -> new ArrayList<String>());
    }

    /** Only notes that it started and ended. */
    public abstract static class NotingModule extends UltiToolsPlugin {
        @Override
        public boolean registerSelf() {
            events().add("start " + getPluginName() + " " + getVersion());
            return !"broken".equals(getVersion());
        }

        @Override
        protected void onUnregister() {
            events().add("end " + getPluginName() + " " + getVersion());
        }
    }

    /** What the others can use. */
    @EnableAutoRegister
    public static class ShopModule extends NotingModule {
    }

    /** Has nothing to do with the shop. */
    @EnableAutoRegister
    public static class BankModule extends NotingModule {
    }

    /** Starts the module in its JAR. */
    public static class ShopPlugin extends ModulePlugin {
    }

    /** Cannot start without the shop. */
    @EnableAutoRegister
    @PluginDependency(depends = "Shop")
    public static class AuctionModule extends NotingModule {
        @Override
        public boolean registerSelf() {
            return super.registerSelf() && ShopModule.class.getClassLoader() != getClass().getClassLoader();
        }
    }

    /** Cannot start without the shop, and names it by its class. */
    @EnableAutoRegister
    @PluginDependency(depends = "ShopModule")
    public static class AuctionByClassModule extends NotingModule {
    }

    /** Uses the shop when it is there. */
    @EnableAutoRegister
    @PluginDependency(softDepends = "Shop")
    public static class AdvertModule extends NotingModule {
    }
}
