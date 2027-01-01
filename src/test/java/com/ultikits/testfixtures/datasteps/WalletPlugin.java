package com.ultikits.testfixtures.datasteps;

import com.ultikits.testfixtures.datasteps.Wallets.Wallet;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.interfaces.DataSteps;
import org.bukkit.plugin.java.JavaPlugin;

public class WalletPlugin extends JavaPlugin implements DataSteps {
    public DataSteps plan = Wallets::declareBoth;

    @Override
    public void declare(Steps steps) {
        plan.declare(steps);
    }

    public String connectAndRead() {
        UltiToolsAPI.connect(this);
        return UltiToolsAPI.getDataOperator(this, Wallet.class).getById("b").receipt;
    }
}
