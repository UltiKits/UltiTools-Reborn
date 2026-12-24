package com.ultikits.ultitools.ui;

import java.time.Duration;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

/** How to create a container. Immutable. */
public final class ContainerSpec {
    /** Maximum number of container indexes. */
    public static final int MAX_SIZE = 4096;

    /**
     * Optional chest gestures for real items in editable storage bindings.
     *
     * @since 7.4.0
     */
    public enum StorageGesture {
        /** Double-click to collect similar items from enabled bindings and player storage into the cursor. */
        COLLECT_TO_CURSOR,
        /** Exchange the bound item and the viewer's offhand item. */
        OFFHAND_SWAP,
        /** Drag across enabled bindings and player storage in one gesture. */
        CROSS_DRAG
    }

    private final ContainerKind kind;
    private final int size;
    private final TransferPolicy policy;
    private final Set<StorageGesture> storageGestures;
    private final @Nullable Disposition disposition;
    private final @Nullable ContainerStore store;
    private final Duration commitTimeout;
    private final @Nullable UndeliveredHandler undelivered;
    private final boolean endWhenUnviewed;
    private final boolean returnDuringQuit;
    private final Consumer<ContainerChange> onChange;
    private final @Nullable UUID contributor;
    private final List<ItemStack> initial;
    private final List<ItemStack> baseline;

    private ContainerSpec(Builder builder) {
        kind = builder.kind;
        size = builder.size;
        policy = builder.policy;
        storageGestures = Set.copyOf(builder.storageGestures);
        disposition = builder.disposition;
        store = builder.store;
        commitTimeout = builder.commitTimeout;
        undelivered = builder.undelivered;
        endWhenUnviewed = builder.endWhenUnviewed;
        returnDuringQuit = builder.returnDuringQuit;
        onChange = builder.onChange;
        contributor = builder.contributor;
        initial = copyItems(builder.initial, "initial");
        baseline = copyItems(builder.baseline, "baseline");
    }

    /** Real items. A disposition is required. @throws IllegalArgumentException outside 1..{@value #MAX_SIZE} */
    public static Builder storage(int size) { return new Builder(ContainerKind.STORAGE, size); }
    /** Copies (editors of definitions): put-in copies, take-out deletes the copy; no disposition, store or handler. */
    public static Builder template(int size) { return new Builder(ContainerKind.TEMPLATE, size); }
    /** Whether items are real or template copies. */
    public ContainerKind kind() { return kind; }
    /** The number of indexes. */
    public int size() { return size; }
    /** The transfer policy. */
    public TransferPolicy policy() { return policy; }
    /**
     * Enabled storage gestures; immutable and empty by default.
     *
     * @since 7.4.0
     */
    public Set<StorageGesture> storageGestures() { return storageGestures; }
    /** The storage disposition; absent for templates. */
    public Optional<Disposition> disposition() { return Optional.ofNullable(disposition); }
    /** The optional store. */
    public Optional<ContainerStore> store() { return Optional.ofNullable(store); }
    /** Maximum time to wait for a store answer. */
    public Duration commitTimeout() { return commitTimeout; }
    /** The storage handler; absent for templates. */
    public Optional<UndeliveredHandler> undelivered() { return Optional.ofNullable(undelivered); }
    /** Whether the last screen's close ends the container. */
    public boolean endWhenUnviewed() { return endWhenUnviewed; }
    /**
     * Whether items owed to a quitting player go into their inventory before the server saves it.
     *
     * @since 7.10.0
     */
    public boolean returnDuringQuit() { return returnDuringQuit; }
    /** Listener invoked after each applied transfer. */
    public Consumer<ContainerChange> onChange() { return onChange; }
    /** Contributor of {@link #initial()}, absent when baseline contents were selected. */
    public Optional<UUID> contributor() { return Optional.ofNullable(contributor); }
    /** Contributed initial contents; copies, empty stacks when a baseline was selected. */
    public List<ItemStack> initial() { return copyItems(initial, "initial"); }
    /** Baseline contents; copies, empty stacks when contributed initial contents were selected. */
    public List<ItemStack> baseline() { return copyItems(baseline, "baseline"); }

    static ItemStack copyItem(ItemStack item, String name) {
        Objects.requireNonNull(item, name);
        return item.isEmpty() ? ItemStack.empty() : item.clone();
    }

    static List<ItemStack> copyItems(List<ItemStack> items, String name) {
        Objects.requireNonNull(items, name);
        return items.stream().map(item -> copyItem(item, name)).toList();
    }

    /** Reusable builder. The last initial/baseline selection wins. */
    public static final class Builder {
        private final ContainerKind kind;
        private final int size;
        private TransferPolicy policy = TransferPolicy.allowAll();
        private final Set<StorageGesture> storageGestures = EnumSet.noneOf(StorageGesture.class);
        private @Nullable Disposition disposition;
        private @Nullable ContainerStore store;
        private Duration commitTimeout = Duration.ofSeconds(30);
        private @Nullable UndeliveredHandler undelivered;
        private boolean endWhenUnviewed = true;
        private boolean returnDuringQuit;
        private Consumer<ContainerChange> onChange = ignored -> { /* No listener by default. */ };
        private @Nullable UUID contributor;
        private List<ItemStack> initial;
        private List<ItemStack> baseline;

        private Builder(ContainerKind kind, int size) {
            if (size < 1 || size > MAX_SIZE) {
                throw new IllegalArgumentException("size must be in 1.." + MAX_SIZE);
            }
            this.kind = kind;
            this.size = size;
            initial = emptyContents();
            baseline = emptyContents();
        }

        private List<ItemStack> emptyContents() { return Collections.nCopies(size, ItemStack.empty()); }
        /** Default {@link TransferPolicy#allowAll()}. */
        public Builder policy(TransferPolicy policy) { this.policy = Objects.requireNonNull(policy, "policy"); return this; }
        /** Required for storage; rejected for template. */
        public Builder disposition(Disposition disposition) {
            this.disposition = Objects.requireNonNull(disposition, "disposition");
            return this;
        }
        /** Required when the disposition is COMMIT; rejected otherwise. Enables {@link SlotContainer#commit()}. */
        public Builder store(ContainerStore store) { this.store = Objects.requireNonNull(store, "store"); return this; }
        /** Default 30 s; positive, at most 10 minutes. A store answer later than this counts as Unknown. */
        public Builder commitTimeout(Duration timeout) {
            Objects.requireNonNull(timeout, "timeout");
            if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofMinutes(10)) > 0) {
                throw new IllegalArgumentException("timeout must be positive and at most 10 minutes");
            }
            commitTimeout = timeout;
            return this;
        }
        /** Required for storage (items owed to a player who cannot receive them). */
        public Builder undelivered(UndeliveredHandler handler) {
            undelivered = Objects.requireNonNull(handler, "handler");
            return this;
        }
        /**
         * Default true: the container ends as soon as no session shows it any more, whatever the reason: the last
         * showing session closes (in that session's close step, after its screen closes and before its result
         * completes), or {@link GridSession#update} gives every showing session a snapshot that no longer binds it.
         * Showing another grid that binds the same container hands it over without ending it; paging within the same
         * container never ends it. Opening any intent that does not bind it (a Confirm, a Form, another grid) for its
         * last viewer ends it, so a module that opens sub-screens over a container and comes back builds it with
         * {@code endWhenUnviewed(false)} and calls {@link SlotContainer#end()} or {@link SlotContainer#drain()} itself.
         * As of 7.10.0, a question asked with {@link GridSession#ask} does not end it: the grid still shows it.
         * A container that was never shown does not end this way. As of 7.10.0, a session accepted on the server
         * thread keeps the container alive while its screen is still waiting to open.
         */
        public Builder endWhenUnviewed(boolean end) { endWhenUnviewed = end; return this; }
        /**
         * Default false: items owed to a player who quits go to the {@link UndeliveredHandler}. When true, they go
         * into that player's inventory inside {@link org.bukkit.event.player.PlayerQuitEvent}, before the server
         * saves it. Only for {@link Disposition#RETURN_TO_CONTRIBUTORS}. Applies to module and connected
         * external-plugin callers alike.
         *
         * <p>At {@code LOWEST} priority of the quit event, the framework closes every session of the quitting player
         * that shows this container and completes its result with {@link CloseReason#DISCONNECTED}, instead of on a
         * later tick. If the container ends there, because {@link #endWhenUnviewed} is true and nobody else views it
         * or because a result callback calls {@link SlotContainer#end()}, the quitting player's own contributions are
         * returned at once. A plugin that saves or swaps inventories in the same event sees them if its listener runs
         * after the framework's. An {@code end()} called later in the same event still returns them before the server
         * saves, in the framework's {@code MONITOR} listener.
         *
         * <p>The option only changes when and how a return happens. It does not end a container that someone else
         * still views or that has {@code endWhenUnviewed(false)}. Other contributors get their items the usual way:
         * on their next tick if online, otherwise through the handler. Nothing is dropped in the world for a quitting
         * player: what does not fit into their storage slots, everything if they are dead (a respawn discards the
         * inventory), and everything owed after the event go to the handler.
         *
         * @since 7.10.0
         */
        public Builder returnDuringQuit(boolean enabled) { returnDuringQuit = enabled; return this; }
        /** Called after each applied transfer, on the container's thread; exceptions are logged and swallowed. */
        public Builder onChange(Consumer<ContainerChange> listener) {
            onChange = Objects.requireNonNull(listener, "listener");
            return this;
        }
        /** Initial contents, counted as put in by {@code contributor} (the RETURN disposition gives them back to them). Storage only: a template rejects it at {@link #build()}. */
        public Builder initial(UUID contributor, List<ItemStack> contents) {
            Objects.requireNonNull(contributor, "contributor");
            List<ItemStack> copy = sizedCopy(contents);
            this.contributor = contributor;
            initial = copy;
            baseline = emptyContents();
            return this;
        }
        /** Initial contents that are the baseline (for example read from storage); not owed to anyone. */
        public Builder baseline(List<ItemStack> contents) {
            List<ItemStack> copy = sizedCopy(contents);
            contributor = null;
            initial = emptyContents();
            baseline = copy;
            return this;
        }
        private List<ItemStack> sizedCopy(List<ItemStack> contents) {
            List<ItemStack> copy = copyItems(contents, "contents");
            if (copy.size() != size) {
                throw new IllegalArgumentException("contents must have container size");
            }
            return copy;
        }
        private void validate() {
            if (kind == ContainerKind.TEMPLATE) {
                validateTemplate();
            } else {
                validateStorage();
            }
        }
        private void validateTemplate() {
            if (disposition != null || store != null || undelivered != null || contributor != null) {
                throw new IllegalArgumentException("templates have no disposition, store, undelivered handler or contributed initial contents");
            }
            if (!storageGestures.isEmpty()) { throw new IllegalArgumentException("templates cannot enable storage gestures"); }
            if (returnDuringQuit) { throw new IllegalArgumentException("templates have no items to return during a quit"); }
        }
        private void validateStorage() {
            if (disposition == null || undelivered == null) {
                throw new IllegalArgumentException("storage requires a disposition and undelivered handler");
            }
            if (disposition == Disposition.COMMIT && store == null) {
                throw new IllegalArgumentException("COMMIT requires a store");
            }
            if (store != null && disposition != Disposition.COMMIT) {
                throw new IllegalArgumentException("only COMMIT containers have a store");
            }
            if (returnDuringQuit && disposition != Disposition.RETURN_TO_CONTRIBUTORS) {
                throw new IllegalArgumentException("returnDuringQuit requires RETURN_TO_CONTRIBUTORS");
            }
        }
        /**
         * Adds optional gestures to this storage container. Applies to module and connected external-plugin
         * callers of {@link UiService#container(ContainerSpec)}. Nothing is enabled by default. The chest
         * backend still cancels native movement and applies each gesture only if all its bound transfers
         * are allowed in full by the {@link TransferPolicy}. Templates cannot enable these gestures.
         *
         * @param gestures gestures to add to this builder's enabled set
         * @return this builder
         * @throws NullPointerException if the array or any of its elements is null
         * @since 7.4.0
         */
        public Builder allowGestures(StorageGesture... gestures) {
            storageGestures.addAll(List.of(gestures));
            return this;
        }

        /**
         * @throws IllegalArgumentException on a missing required or a forbidden attribute: storage without a
         * disposition or an undelivered handler, COMMIT without a store, a store with any other disposition,
         * {@link #returnDuringQuit} with any disposition but RETURN_TO_CONTRIBUTORS, or a template with a
         * disposition, a store, an undelivered handler, contributed initial contents, enabled storage gestures or
         * {@code returnDuringQuit}
         */
        public ContainerSpec build() { validate(); return new ContainerSpec(this); }
    }
}
