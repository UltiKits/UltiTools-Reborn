package fixture.sibling;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.ComponentScan;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Table;

/** A marker and component supplied by a class-path root other than the module's own output. */
@Service
public class SiblingService {
    @Configuration
    @ComponentScan("fixture.splitdata")
    public static class SiblingConfiguration {
    }

    @Table("split_layout_sibling_visits")
    public static class SiblingVisit extends BaseDataEntity<String> {
    }
}
