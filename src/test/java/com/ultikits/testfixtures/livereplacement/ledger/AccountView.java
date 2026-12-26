package com.ultikits.testfixtures.livereplacement.ledger;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

/** A second mapping of the table of {@link Account}, with a field of its own. */
@Table("ledger_account")
public class AccountView extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("trades")
    private int trades;

    @Column("remark")
    private String remark;

    public int getTrades() {
        return trades;
    }

    public void setTrades(int trades) {
        this.trades = trades;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
