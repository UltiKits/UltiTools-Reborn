package fixture.inprocess;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;

/** Stores notes as a module author would. Nothing in it knows about the test kit. */
@Service
public class NoteVault {
    @Autowired
    private FixtureModule module;

    /** Takes the note only once it is stored, and tells the caller to keep it otherwise. */
    public boolean deposit(String label) {
        try {
            notes().insert(new FixtureNote(label));
            return true;
        } catch (DataAccessException failure) {
            return false;
        }
    }

    @Transactional
    public void depositWithVisit(String label) {
        notes().insert(new FixtureNote(label));
        module.getDataOperator(FixtureModule.Visit.class).insert(new FixtureModule.Visit());
    }

    public DataOperator<FixtureNote> notes() {
        return module.getDataOperator(FixtureNote.class);
    }
}
