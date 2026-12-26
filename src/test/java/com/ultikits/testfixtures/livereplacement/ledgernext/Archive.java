package com.ultikits.testfixtures.livereplacement.ledgernext;

import com.ultikits.testfixtures.livereplacement.LedgerCopy;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

@Table("ledger_archive")
public class Archive extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    static {
        LedgerCopy.Hook.INITIALIZE_ARCHIVE.run();
    }

    @Column("amount")
    private int amount;

    public int getAmount() {
        return amount;
    }
}
