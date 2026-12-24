package fixture.inprocess;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.interfaces.DataOperator;

/** Completes itself from another table when it is loaded. */
@Table("fixture_links")
public class FixtureLink extends BaseDataEntity<String> {
    private static DataOperator<FixtureNote> notes;

    @Column("note_id")
    private String noteId;
    private String label;

    public FixtureLink() {
    }

    public FixtureLink(String noteId) {
        this.noteId = noteId;
    }

    public static void readNotesFrom(DataOperator<FixtureNote> operator) {
        notes = operator;
    }

    @Override
    public void onLoad() {
        label = notes.getById(noteId).getLabel();
    }

    public String getLabel() {
        return label;
    }
}
