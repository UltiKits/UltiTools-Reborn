package io.papermc.paper.configuration;

/** Stands in for the part of Paper's own settings that holds the restart script from 26.4. */
public final class GlobalConfiguration {

    private static final GlobalConfiguration CURRENT = new GlobalConfiguration();

    public final Watchdog watchdog = new Watchdog();

    private GlobalConfiguration() { }

    public static GlobalConfiguration get() {
        return CURRENT;
    }

    /** The section of that name. */
    public static final class Watchdog {
        public final String restartScript = "./from-paper.sh";
    }
}
