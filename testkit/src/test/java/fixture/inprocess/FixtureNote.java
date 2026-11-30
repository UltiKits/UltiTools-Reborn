package fixture.inprocess;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

@Table("fixture_notes")
public class FixtureNote extends BaseDataEntity<String> {
    @Column("label")
    private String label;

    public FixtureNote() {
    }

    public FixtureNote(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
