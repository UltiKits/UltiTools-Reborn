package com.ultikits.testfixtures.livereplacement.ledger;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

@Table("ledger_account")
public class Account extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    public enum Grade { IRON, GOLD }

    @Column("trades")
    private int trades;

    @Column("note")
    private String note;

    @Column("grade")
    private Grade grade;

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
}
