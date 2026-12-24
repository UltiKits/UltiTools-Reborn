package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Index;
import com.ultikits.ultitools.annotations.Table;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;

/**
 * One batch of items owed to a player. Rows outlive framework versions: never rename, retype or
 * reuse a column, only add nullable ones, and raise {@link #FORMAT} when {@code items} or the meaning
 * of a column changes. A server leaves rows of a newer format alone.
 */
@ApiStatus.Internal
@Getter
@Setter(AccessLevel.PACKAGE)
@EqualsAndHashCode(callSuper = true)
@Table(OwedItemRow.TABLE)
@Index({"player", "state"})
public class OwedItemRow extends BaseDataEntity<String> {
    static final String TABLE = "ultitools_owed_items";
    /** Format 1: {@code items} is the Base64 form of {@link ItemStack#serializeItemsAsBytes}. */
    static final int FORMAT = 1;
    /** Owed, and nobody is delivering it. */
    static final String WAITING = "WAITING";
    /** Claimed by {@code server}. It stays like this if that server stops before it knows the result. */
    static final String DELIVERING = "DELIVERING";
    /** Handed over. */
    static final String DELIVERED = "DELIVERED";
    /** An administrator decided that nothing more is owed after an unfinished delivery. */
    static final String VOIDED = "VOIDED";

    private static final long serialVersionUID = 1L;

    @Column(value = "format", type = "INT")
    private int format;
    /** {@code module:<name>} or {@code plugin:<name>}. */
    @Column("owner")
    private String owner;
    @Column(value = "player", type = "VARCHAR(36)")
    private String player;
    @Column("reason")
    private String reason;
    /** What is still owed; after the delivery, what was handed over last. */
    @Column(value = "items", type = "MEDIUMTEXT")
    private String items;
    @Column(value = "state", type = "VARCHAR(16)")
    private String state;
    /** Epoch milliseconds, as are the other two times. */
    @Column(value = "created", type = "BIGINT")
    private long created;
    /** Identifies the last attempt or administrator's decision. Each has a new one, so a stale copy of a row can never be claimed. */
    @Column(value = "claim", type = "VARCHAR(36)")
    private String claim;
    /** The server that made the last attempt. */
    @Column("server")
    private String server;
    @Column(value = "started", type = "BIGINT")
    private long started;
    /** Zero until nothing is owed any more. */
    @Column(value = "finished", type = "BIGINT")
    private long finished;

    static OwedItemRow of(String owner, UUID player, String reason, List<ItemStack> items) {
        OwedItemRow row = new OwedItemRow();
        row.setId(UUID.randomUUID().toString());
        row.format = FORMAT;
        row.owner = owner;
        row.player = player.toString();
        row.reason = reason;
        row.writeItems(items);
        row.state = WAITING;
        row.created = System.currentTimeMillis();
        return row;
    }

    void writeItems(List<ItemStack> stacks) {
        items = Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(stacks));
    }

    /** @throws IllegalArgumentException if this version cannot read the items */
    List<ItemStack> readItems() {
        if (format != FORMAT) {
            throw new IllegalArgumentException("its format is " + format + " and this version reads " + FORMAT);
        }
        List<ItemStack> stacks = new ArrayList<>();
        try {
            for (ItemStack stack : ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(items))) {
                if (stack != null && !stack.isEmpty()) { stacks.add(stack); }
            }
        } catch (RuntimeException damaged) { // NOPMD - Paper throws unspecified unchecked exceptions for malformed item bytes
            throw new IllegalArgumentException("its items cannot be read", damaged);
        }
        return stacks;
    }

    boolean sameAttempt(OwedItemRow other) {
        return state.equals(other.state) && Objects.equals(claim, other.claim);
    }

    static String describe(List<ItemStack> stacks) {
        return stacks.stream().map(stack -> stack.getAmount() + "x " + stack.getType().getKey())
                .collect(Collectors.joining(", "));
    }
}
