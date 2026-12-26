package com.ultikits.testfixtures.livereplacement.ledger;

import com.ultikits.testfixtures.livereplacement.LedgerCopy;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.interfaces.DataOperator;
import java.util.List;

/** Written as a module author writes one: it uses the public API only. */
@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.livereplacement.ledger")
public class LedgerModule extends UltiToolsPlugin implements LedgerCopy {
    private final Script script;
    private DataOperator<Account> accounts;
    private DataOperator<Seat> seats;
    private DataOperator<Archive> archives;

    public LedgerModule(String folder, String version, Script script) {
        super("Ledger", version, List.of(), List.of(), 0, LedgerModule.class.getName(), folder);
        this.script = script;
    }

    @Override
    public boolean registerSelf() {
        accounts = getDataOperator(Account.class);
        seats = getDataOperator(Seat.class);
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
        Account row = new Account();
        row.setId(id);
        row.setTrades(trades);
        if (accounts.getById(id) == null) {
            accounts.insert(row);
        } else {
            accounts.updateCounted(row);
        }
    }

    @Override
    public void delete(String id) {
        accounts.delById(id);
    }

    @Override
    public void addTradeInTransaction(String id, Runnable work) {
        accounts.transaction(() -> {
            Account row = accounts.getById(id);
            work.run();
            row.setTrades(row.getTrades() + 1);
            accounts.updateCounted(row);
        });
    }

    @Override
    public void saveInTransaction(String id, int trades, Runnable beforeCommit) {
        accounts.transaction(() -> {
            save(id, trades);
            beforeCommit.run();
        });
    }

    @Override
    public void renameInTransaction(String from, String to) {
        accounts.transaction(() -> {
            int trades = trades(from);
            accounts.delById(from);
            save(to, trades);
        });
    }

    @Override
    public void changeEntity(String id, int trades, String tag, boolean update) {
        Account row = accounts.getById(id);
        row.setTrades(trades);
        row.getTags().add(tag);
        if (update) {
            accounts.updateCounted(row);
        }
    }

    @Override
    public List<String> tags(String id) {
        return accounts.getById(id).getTags();
    }

    @Override
    public void saveNote(String id, String note) {
        Account row = accounts.getById(id);
        row.setNote(note);
        accounts.updateCounted(row);
    }

    @Override
    public List<String> unreadable() {
        return List.copyOf(accounts.unreadableIds());
    }

    @Override
    public Integer archived(String id) {
        Archive row = archives().getById(id);
        return row == null ? null : row.getAmount();
    }

    @Override
    public void archive(String id, int amount) {
        Archive row = new Archive();
        row.setId(id);
        row.setAmount(amount);
        if (archives().getById(id) == null) {
            archives().insert(row);
        } else {
            archives().updateCounted(row);
        }
    }

    @Override
    public int archiveIfAbsent(String id, int amount) {
        Archive row = new Archive();
        row.setId(id);
        row.setAmount(amount);
        return archives().insertIfAbsent(row).row().getAmount();
    }

    @Override
    public void saveAndArchiveInTransaction(String id, int trades, int amount) {
        accounts.transaction(() -> {
            archive(id, amount);
            save(id, trades);
        });
    }

    private DataOperator<Archive> archives() {
        if (archives == null) {
            archives = getDataOperator(Archive.class);
        }
        return archives;
    }

    @Override
    public void takeSeat(String id, String place) {
        Seat row = new Seat();
        row.setId(id);
        row.setPlace(place);
        seats.insert(row);
    }

    @Override
    public void moveSeat(String id, String place) {
        seats.update("place", place, id);
    }

    @Override
    public void swapSeats(String first, String second) {
        seats.transaction(() -> {
            String moved = seat(first);
            String freed = seat(second);
            seats.delById(second);
            seats.update("place", freed, first);
            takeSeat(second, moved);
        });
    }

    @Override
    public String seat(String id) {
        Seat row = seats.getById(id);
        return row == null ? null : row.getPlace();
    }

    @Override
    public Integer tradesInOtherView(String id) {
        AccountView row = getDataOperator(AccountView.class).getById(id);
        return row == null ? null : row.getTrades();
    }
}
