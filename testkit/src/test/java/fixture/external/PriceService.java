package fixture.external;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;

import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Service;

/** Offers an external plugin's service through Bukkit, owned by that plugin. */
@Service
public class PriceService implements Prices {
    private final Plugin owner;

    public PriceService(Plugin owner) {
        this.owner = owner;
    }

    @PostConstruct
    public void offer() {
        Bukkit.getServicesManager().register(Prices.class, this, owner, ServicePriority.Normal);
    }

    @PreDestroy
    public void withdraw() {
        Bukkit.getServicesManager().unregister(Prices.class, this);
    }

    @Override
    public int priceOf(String item) {
        return item.length();
    }
}
