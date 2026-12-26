package com.ultikits.testfixtures.livereplacement.ledger;

import com.ultikits.testfixtures.livereplacement.LedgerCopy;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.interfaces.DataOperator;
import java.util.List;

/** Written as a module author writes one: it uses the public API only. */
@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.livereplacement.ledger")
public class LedgerModule extends UltiToolsPlugin implements LedgerCopy {
    private final Script script;
    private DataOperator<Account> accounts;

    public LedgerModule(String folder, String version, Script script) {
        super("Ledger", version, List.of(), List.of(), 0, LedgerModule.class.getName(), folder);
        this.script = script;
    }

    @Override
    public boolean registerSelf() {
        accounts = getDataOperator(Account.class);
        return script.start().test(this);
    }

    @Override
    protected void onUnregister() {
        try {
            script.onUnregister().accept(this);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    void preDestroy() throws Exception {
        script.preDestroy().accept(this);
    }

    @Override
    public Integer trades(String id) {
        Account row = accounts.getById(id);
        return row == null ? null : row.getTrades();
    }

    @Override
    public void save(String id, int trades) {
        Account row = accounts.getById(id);
        if (row == null) {
            row = new Account();
            row.setId(id);
            row.setTrades(trades);
            accounts.insert(row);
        } else {
            row.setTrades(trades);
            accounts.updateCounted(row);
        }
    }

    @Override
    public void delete(String id) {
        accounts.delById(id);
    }

    @Override
    public List<String> unreadable() {
        return List.copyOf(accounts.unreadableIds());
    }

    @Override
    public Object hold(String id) {
        return accounts.getById(id);
    }

    @Override
    public void saveHeld(Object account, int trades) {
        Account row = (Account) account;
        row.setTrades(trades);
        accounts.updateCounted(row);
    }

    @Override
    public void updateTrades(String id, int trades) {
        accounts.update("trades", trades, id);
    }

    @Override
    public void saveInTransaction(String id, int trades, Runnable beforeCommit) {
        accounts.transaction(() -> {
            save(id, trades);
            beforeCommit.run();
        });
    }

    @Override
    public void addTradeInTransaction(String id) {
        accounts.transaction(() -> save(id, trades(id) + 1));
    }

    @Override
    public void addTradeWithModify(String id) {
        ModifyResult result;
        do {
            result = accounts.modify(id, row -> {
                row.setTrades(row.getTrades() + 1);
                return true;
            });
        } while (result == ModifyResult.CONTENDED);
    }

    @Override
    public void replaceInTransaction(String id) {
        accounts.transaction(() -> {
            int trades = trades(id);
            accounts.delById(id);
            save(id, trades);
        });
    }

    @Override
    public void deleteInTransaction(String id) {
        accounts.transaction(() -> accounts.delById(id));
    }

    @Override
    public void saveNote(String id, String note) {
        Account row = accounts.getById(id);
        row.setNote(note);
        accounts.updateCounted(row);
    }

    @Override
    public Integer archived(String id) {
        Archive row = getDataOperator(Archive.class).getById(id);
        return row == null ? null : row.getAmount();
    }

    @Override
    public void archive(String id, int amount) {
        DataOperator<Archive> archives = getDataOperator(Archive.class);
        Archive row = archives.getById(id);
        if (row == null) {
            row = new Archive();
            row.setId(id);
            row.setAmount(amount);
            archives.insert(row);
        } else {
            row.setAmount(amount);
            archives.updateCounted(row);
        }
    }

    @Override
    public int archiveIfAbsent(String id, int amount) {
        Archive row = new Archive();
        row.setId(id);
        row.setAmount(amount);
        return getDataOperator(Archive.class).insertIfAbsent(row).row().getAmount();
    }

    @Override
    public Integer tradesInOtherView(String id) {
        AccountView row = getDataOperator(AccountView.class).getById(id);
        return row == null ? null : row.getTrades();
    }

    @Override
    public void saveInOtherView(String id, int trades, String remark) {
        DataOperator<AccountView> views = getDataOperator(AccountView.class);
        AccountView row = views.getById(id);
        row.setTrades(trades);
        row.setRemark(remark);
        views.updateCounted(row);
    }

    @Override
    public String remark(String id) {
        return getDataOperator(AccountView.class).getById(id).getRemark();
    }
}
