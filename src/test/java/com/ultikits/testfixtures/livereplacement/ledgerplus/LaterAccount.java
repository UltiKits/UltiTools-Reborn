package com.ultikits.testfixtures.livereplacement.ledgerplus;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

/** The accounts as a still later version maps them: new ones start with more lives. */
@Table("ledger_account")
public class LaterAccount extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("lives")
    private int lives = 5;

    public int getLives() {
        return lives;
    }
}
