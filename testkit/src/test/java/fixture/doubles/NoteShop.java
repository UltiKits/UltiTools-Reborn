package fixture.doubles;

import org.bukkit.entity.Player;

import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.utils.EconomyUtils;

import fixture.inprocess.FixtureNote;

/** A service as an author writes it, using only public API. Nothing in it knows about the test kit. */
public final class NoteShop {
    private final DataOperator<FixtureNote> notes;
    private final Messages messages;

    public NoteShop(DataOperator<FixtureNote> notes, Messages messages) {
        this.notes = notes;
        this.messages = messages;
    }

    public boolean buy(Player player, String label, double price) {
        if (!EconomyUtils.withdraw(player, price)) {
            return false;
        }
        notes.insert(new FixtureNote(label));
        messages.sendPath(player, "greet.hello", Arg.string("player", player.getName()));
        return true;
    }
}
