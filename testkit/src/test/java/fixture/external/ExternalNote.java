package fixture.external;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;

/** Uses the table name of the module fixture's note, in this plugin's own database. */
@Table("fixture_notes")
public class ExternalNote extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;
}
