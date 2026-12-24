package com.ultikits.testfixtures.unique;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.Unique;
import com.ultikits.ultitools.exceptions.UniqueConstraintException;
import com.ultikits.ultitools.interfaces.DataOperator;

/**
 * Third-party code that stores at most one block per player and target. It uses only the public API,
 * so a module's {@code getDataOperator} and a connected external plugin's operator serve it equally.
 */
public final class BlockList {
    private final DataOperator<Block> blocks;

    public BlockList(DataOperator<Block> blocks) {
        this.blocks = blocks;
    }

    /** Returns whether this call blocked the player. The rows have random ids. */
    public boolean block(String player, String target) {
        try {
            blocks.insert(new Block(null, player, target));
            return true;
        } catch (UniqueConstraintException alreadyBlocked) {
            return false;
        }
    }

    @Table("unique_block")
    @Unique({"player_uuid", "blocked_uuid"})
    @Unique(value = "ticket", name = "unique_block_ticket")
    public static class Block extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        @Column("player_uuid")
        private String player;
        @Column("blocked_uuid")
        private String target;
        @Column("ticket")
        private Long ticket;
        @Column("note")
        private String note;

        public Block() {
            // For deserialization.
        }

        public Block(String id, String player, String target) {
            setId(id);
            this.player = player;
            this.target = target;
        }

        public String getPlayer() {
            return player;
        }

        public void setPlayer(String player) {
            this.player = player;
        }

        public String getTarget() {
            return target;
        }

        public void setTarget(String target) {
            this.target = target;
        }

        public Long getTicket() {
            return ticket;
        }

        public void setTicket(Long ticket) {
            this.ticket = ticket;
        }

        public String getNote() {
            return note;
        }

        public void setNote(String note) {
            this.note = note;
        }
    }
}
