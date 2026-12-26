package com.ultikits.testfixtures.livereplacement.ledgernext;

import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

@Table("ledger_account")
public class Account extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("trade_count")
    @SerializedName(value = "tradeCount", alternate = "trades")
    private int tradeCount;

    @Column("note")
    @JsonAdapter(NoteAdapter.class)
    private Integer note;

    public int getTrades() {
        return tradeCount;
    }

    public void setTrades(int trades) {
        this.tradeCount = trades;
    }

    public Integer getNote() {
        return note;
    }

    public void setNote(Integer note) {
        this.note = note;
    }
}
