package fixture.inprocess;

import org.bukkit.Bukkit;
import org.bukkit.plugin.ServicePriority;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Service;

/** Offers a module's service through Bukkit. A module is not a Bukkit plugin, so UltiTools is the registered owner. */
@Service
public class QuoteService implements Quotes {
    @PostConstruct
    public void offer() {
        Bukkit.getServicesManager().register(Quotes.class, this, UltiTools.getInstance(), ServicePriority.Normal);
    }

    @PreDestroy
    public void withdraw() {
        Bukkit.getServicesManager().unregister(Quotes.class, this);
    }

    @Override
    public String quoteOfTheDay() {
        return "Measure twice, cut once.";
    }
}
