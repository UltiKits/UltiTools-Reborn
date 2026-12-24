package com.ultikits.ultitools.text;

import java.util.List;
import java.util.function.IntFunction;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;

/**
 * One page of a list shown in chat. It only selects the entries and links the neighbouring pages; the lines come from
 * the caller's own messages:
 * <pre>{@code
 * ChatPage<Mail> page = ChatPage.of(mails, 8, number);
 * int position = page.first();
 * for (Mail mail : page.entries()) {
 *     messages.sendPath(sender, "mail.line", Arg.number("position", position++), Arg.string("subject", mail.subject()));
 * }
 * messages.sendPath(sender, "mail.footer", Arg.component("pages", page.turner(n -> "/mail list " + n)));
 * }</pre>
 *
 * <p>To let a later command act on "number 2 of the list I was just shown", keep the shown list itself, for example in
 * a {@code Map<UUID, List<Mail>>} field annotated with
 * {@link com.ultikits.ultitools.annotations.PlayerCache @PlayerCache}. The list may have changed since.
 *
 * <p>Immutable.
 * @param <T> the entry type
 * @since 7.10.0
 */
public final class ChatPage<T> {
    private final List<T> entries;
    private final int number;
    private final int pages;
    private final int first;

    private ChatPage(List<T> entries, int number, int pages, int first) {
        this.entries = entries;
        this.number = number;
        this.pages = pages;
        this.first = first;
    }

    /**
     * Selects one page.
     * @param all the whole list, without null elements; the page's entries are copied
     * @param size entries per page
     * @param number the page, from 1; a lower number selects the first page and a higher one the last page
     * @param <T> the entry type
     * @return the page; an empty list has one page without entries
     * @throws IllegalArgumentException if {@code size} is less than 1
     */
    public static <T> ChatPage<T> of(List<? extends T> all, int size, int number) {
        if (size < 1) {
            throw new IllegalArgumentException("A page must hold at least one entry: " + size);
        }
        int pages = Math.max(1, Math.ceilDiv(all.size(), size));
        int shown = Math.clamp(number, 1, pages);
        int from = (shown - 1) * size;
        // Subtract before comparing: from + size can overflow.
        int to = from + Math.min(size, all.size() - from);
        return new ChatPage<>(List.copyOf(all.subList(from, to)), shown, pages, from + 1);
    }

    /** The entries of this page. */
    public List<T> entries() { return entries; }

    /** This page's number, from 1. */
    public int number() { return number; }

    /** The number of pages; at least 1. */
    public int pages() { return pages; }

    /** The position in the whole list, from 1, of this page's first entry. */
    public int first() { return first; }

    /**
     * Returns {@code \u00AB 2/5 \u00BB}. Clicking an arrow runs the command for the page before or after; an arrow is left out
     * where there is no such page. It has no colour of its own and takes that of the message around it.
     * @param command returns the command, with its leading slash, that shows the given page
     * @return a component, for example for {@link Arg#component}
     */
    public Component turner(IntFunction<String> command) {
        TextComponent.Builder line = Component.text();
        if (number > 1) {
            line.append(Component.text("\u00AB ").clickEvent(ClickEvent.runCommand(command.apply(number - 1))));
        }
        line.append(Component.text(number + "/" + pages));
        if (number < pages) {
            line.append(Component.text(" \u00BB").clickEvent(ClickEvent.runCommand(command.apply(number + 1))));
        }
        return line.build();
    }
}
