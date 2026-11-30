package example.externalplugin;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;

@Table("external_fixture_rows")
public final class FixtureRow extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    public static final String EXAMPLE_ID = "external-plugin-owned-row";
}
