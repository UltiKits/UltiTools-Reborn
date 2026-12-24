package com.ultikits.testfixtures.modify;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.interfaces.DataOperator;

/**
 * Third-party code that spends money with {@code DataOperator#modify}. It uses only the public API, so a
 * module's {@code getDataOperator} and a connected external plugin's operator serve it equally.
 */
public final class WalletService {
    private final DataOperator<Wallet> wallets;

    public WalletService(DataOperator<Wallet> wallets) {
        this.wallets = wallets;
    }

    /** Takes {@code amount} from the wallet, or writes nothing when it holds less. */
    public ModifyResult withdraw(String id, long amount) {
        return wallets.modify(id, wallet -> {
            if (wallet.getCash() < amount) {
                return false;
            }
            wallet.setCash(wallet.getCash() - amount);
            return true;
        });
    }

    @Table("modify_wallet")
    public static class Wallet extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        // The default text column, as most third-party entities declare their fields.
        @Column("owner")
        private String owner;
        @Column("cash")
        private long cash;
        @Column("note")
        private String note;
        @Column("updates")
        private long updates;
        private transient int loads;

        public Wallet() {
            // For deserialization.
        }

        public Wallet(String id, String owner, long cash) {
            setId(id);
            this.owner = owner;
            this.cash = cash;
        }

        @Override
        public void onLoad() {
            loads++;
        }

        @Override
        public void onUpdate() {
            updates++;
        }

        public int getLoads() {
            return loads;
        }

        public long getUpdates() {
            return updates;
        }

        public String getOwner() {
            return owner;
        }

        public void setOwner(String owner) {
            this.owner = owner;
        }

        public long getCash() {
            return cash;
        }

        public void setCash(long cash) {
            this.cash = cash;
        }

        public String getNote() {
            return note;
        }

        public void setNote(String note) {
            this.note = note;
        }
    }
}
