package fixture.splitdata;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Table;

@Table("outside_visits")
public class OutsideVisit extends BaseDataEntity<String> {
    @Table("explicit_visits")
    public static class DeclaredVisit extends BaseDataEntity<String> {
    }

    @Service
    public static class NestedModuleService {
    }
}
