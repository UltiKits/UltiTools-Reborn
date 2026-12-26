package com.ultikits.ultitools.testkit.data;

import java.sql.SQLException;

/** Its name stays in an error of the framework, which leaves the message out. */
final class PlannedConnectionLoss extends SQLException {
    private static final long serialVersionUID = 1L;

    PlannedConnectionLoss() {
        super("Connection lost (planned by StorageFaults)", "08006");
    }
}
