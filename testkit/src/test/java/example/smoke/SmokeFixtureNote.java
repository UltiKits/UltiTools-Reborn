package example.smoke;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

@Table("smoke_fixture_notes")
public final class SmokeFixtureNote extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("label")
    private String label;

    public SmokeFixtureNote() {
        // The data operator uses this constructor when reading rows.
    }

    public SmokeFixtureNote(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
