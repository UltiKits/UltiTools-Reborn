package example.restart.plugin;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;

@Table("restart_fixture_notes")
public final class StoredNote extends BaseDataEntity<String> {
    private static final long serialVersionUID = 1L;

    @Column("label")
    private String label;

    public StoredNote() {
        // The data operator uses this constructor when reading rows.
    }

    public StoredNote(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
