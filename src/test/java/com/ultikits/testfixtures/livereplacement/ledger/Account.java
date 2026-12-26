package com.ultikits.testfixtures.livereplacement.ledger;

import com.ultikits.testfixtures.livereplacement.LedgerCopy;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import java.util.ArrayList;
import java.util.List;

@Table("ledger_account")
public class Account extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("trades")
    private int trades;

    @Column("note")
    private String note;

    @Column("tags")
    private List<String> tags = new ArrayList<>();

    @Override
    public void onDelete() {
        LedgerCopy.Hook.DELETE_ACCOUNT.run();
    }

    public List<String> getTags() {
        return tags;
    }

    public int getTrades() {
        return trades;
    }

    public void setTrades(int trades) {
        this.trades = trades;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }
}
