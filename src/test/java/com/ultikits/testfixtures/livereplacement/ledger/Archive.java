package com.ultikits.testfixtures.livereplacement.ledger;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

@Table("ledger_archive")
public class Archive extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("amount")
    private int amount;

    public int getAmount() {
        return amount;
    }

    public void setAmount(int amount) {
        this.amount = amount;
    }
}
