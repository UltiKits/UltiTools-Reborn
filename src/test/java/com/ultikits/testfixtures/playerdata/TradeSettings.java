package com.ultikits.testfixtures.playerdata;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

/** One row per player: the id is the player's UUID. */
@Table("player_trade_settings")
public class TradeSettings extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("enabled")
    private boolean enabled = true;
    @Column("trades")
    private int trades;

    protected TradeSettings() {
        // Creates the row of a player who has none, and reads stored ones.
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getTrades() {
        return trades;
    }

    public void setTrades(int trades) {
        this.trades = trades;
    }
}
