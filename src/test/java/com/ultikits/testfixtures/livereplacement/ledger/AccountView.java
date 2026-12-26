package com.ultikits.testfixtures.livereplacement.ledger;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

/** A second mapping of the table of {@link Account}. */
@Table("ledger_account")
public class AccountView extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("trades")
    private int trades;

    public int getTrades() {
        return trades;
    }

    public void setTrades(int trades) {
        this.trades = trades;
    }
}
