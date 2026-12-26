package com.ultikits.testfixtures.livereplacement.ledgerplus;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

/** Has two fields and one grade more than the version before. */
@Table("ledger_account")
public class Account extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    public enum Grade { IRON, GOLD, DIAMOND }

    @Column("trades")
    private int trades;

    @Column("note")
    private String note;

    @Column("grade")
    private Grade grade;

    @Column("coins")
    private int coins;

    @Column("lives")
    private int lives = 3;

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

    public Grade getGrade() {
        return grade;
    }

    public void setGrade(Grade grade) {
        this.grade = grade;
    }

    public int getCoins() {
        return coins;
    }

    public void setCoins(int coins) {
        this.coins = coins;
    }
}
