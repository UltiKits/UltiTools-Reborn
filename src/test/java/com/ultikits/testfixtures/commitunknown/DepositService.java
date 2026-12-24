package com.ultikits.testfixtures.commitunknown;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException;
import com.ultikits.ultitools.interfaces.DataOperator;

/**
 * Third-party code that pays exactly once even when a commit's outcome is unknown. It uses only the
 * public API, so a module's {@code getDataOperator} and a connected external plugin's operators serve
 * it equally.
 */
public final class DepositService {
    private final DataOperator<Account> accounts;
    private final DataOperator<Payment> payments;

    public DepositService(DataOperator<Account> accounts, DataOperator<Payment> payments) {
        this.accounts = accounts;
        this.payments = payments;
    }

    /** Pays {@code amount} once for {@code paymentId}, and reports whether a second attempt was needed. */
    public boolean deposit(String paymentId, String accountId, long amount) {
        try {
            payOnce(paymentId, accountId, amount);
            return false;
        } catch (CommitOutcomeUnknownException unknown) {
            payOnce(paymentId, accountId, amount);
            return true;
        }
    }

    private void payOnce(String paymentId, String accountId, long amount) {
        payments.transaction(() -> {
            if (!payments.insertIfAbsent(new Payment(paymentId)).created()) {
                return;
            }
            ModifyResult credited = accounts.modify(accountId, account -> {
                account.setCash(account.getCash() + amount);
                return true;
            });
            if (credited != ModifyResult.WRITTEN) {
                throw new IllegalStateException("Not credited: " + credited);
            }
        });
    }

    @Table("cou_account")
    public static class Account extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        @Column("cash")
        private long cash;

        public Account() {
            // For deserialization.
        }

        public Account(String id, long cash) {
            setId(id);
            this.cash = cash;
        }

        public long getCash() {
            return cash;
        }

        public void setCash(long cash) {
            this.cash = cash;
        }
    }

    @Table("cou_payment")
    public static class Payment extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        @Column("note")
        private String note = "deposit";

        public Payment() {
            // For deserialization.
        }

        public Payment(String id) {
            setId(id);
        }

        public String getNote() {
            return note;
        }

        public void setNote(String note) {
            this.note = note;
        }
    }
}
