package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A month calendar with inclusive bounds. Supply today in your chosen time zone.
 * Keep the cursor in page state, separate from the nullable selection. On a browse
 * action replace the cursor with the supplied date, including the day. The plain
 * view uses it to show just one calendar row at a time. Both action factories
 * must be pure and return non-null actions.
 * <pre>{@code
 * LocalDate today = LocalDate.of(2024, 9, 1);
 * Node<String> dates = DatePicker.builder(today, d -> "pick " + d, d -> "browse " + d)
 *     .today(today).min(today).max(today.plusMonths(2)).disabled(Set.of(today.plusDays(2))).build();
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class DatePicker<A> implements UiComponent<A> {
    private static final int PITCH = 15;
    private static final int HEADER = 30;
    private final LocalDate cursor;
    private final LocalDate today;
    private final LocalDate selected;
    private final LocalDate min;
    private final LocalDate max;
    private final DayOfWeek weekStart;
    private final Set<LocalDate> disabled;
    private final Function<LocalDate, A> pick;
    private final Function<LocalDate, A> browse;

    /** Defaults to Monday, all dates enabled, no today marker and no selection.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Builder<A> builder(LocalDate cursor, Function<LocalDate, A> pick, Function<LocalDate, A> browse) {
        return new Builder<>(cursor, pick, browse);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<A> {
        private final LocalDate cursor;
        private final Function<LocalDate, A> pick;
        private final Function<LocalDate, A> browse;
        private LocalDate today;
        private LocalDate selected;
        private LocalDate min = LocalDate.MIN;
        private LocalDate max = LocalDate.MAX;
        private DayOfWeek weekStart = DayOfWeek.MONDAY;
        private Set<LocalDate> disabled = Set.of();

        private Builder(LocalDate cursor, Function<LocalDate, A> pick, Function<LocalDate, A> browse) {
            this.cursor = Objects.requireNonNull(cursor);
            this.pick = Objects.requireNonNull(pick);
            this.browse = Objects.requireNonNull(browse);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> today(@Nullable LocalDate value) { today = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> selected(@Nullable LocalDate value) { selected = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> min(LocalDate value) { min = Objects.requireNonNull(value); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> max(LocalDate value) { max = Objects.requireNonNull(value); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> weekStart(DayOfWeek value) { weekStart = Objects.requireNonNull(value); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> disabled(Set<LocalDate> value) { disabled = Objects.requireNonNull(value); return this; }
        /** The cursor must be within the bounds but may be disabled.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public DatePicker<A> build() { return new DatePicker<>(this); }
    }

    private DatePicker(Builder<A> b) {
        cursor = b.cursor;
        today = b.today;
        selected = b.selected;
        min = b.min;
        max = b.max;
        weekStart = b.weekStart;
        pick = b.pick;
        browse = b.browse;
        disabled = Set.copyOf(b.disabled);
        if (cursor.isBefore(min) || cursor.isAfter(max)) {
            throw new IllegalArgumentException("DatePicker cursor outside range");
        }
    }

    private int column(LocalDate date) {
        return Math.floorMod(date.getDayOfWeek().getValue() - weekStart.getValue(), 7);
    }

    private boolean enabled(LocalDate date) {
        return !date.isBefore(min) && !date.isAfter(max) && !disabled.contains(date);
    }

    private String title(BuildScope scope) {
        if (cursor.getYear() <= 0) return cursor.getMonthValue() + "/" + cursor.getYear();
        return cursor.format(DateTimeFormatter.ofLocalizedPattern("yMMMM").withLocale(scope.locale()));
    }

    private static String translated(BuildScope scope, MessageKey message, String fallback) {
        String text = scope.plain(Text.of(message));
        return text.isBlank() || text.equals(message.translationKey()) ? fallback : text;
    }

    private String heading(BuildScope scope, int pitch) {
        String full = title(scope);
        if (scope.width(Text.plain(full), FontSize.BODY, true) <= 5 * pitch - 2) return full;
        return cursor.getMonthValue() + "/" + cursor.getYear();
    }

    private static List<String> weekdays(BuildScope scope, int width) {
        var days = List.of(DayOfWeek.values());
        var names = days.stream().map(day -> day.getDisplayName(TextStyle.SHORT, scope.locale())).toList();
        if (fits(names, scope, width)) return names;
        var prefixes = names.stream().map(DatePicker::prefix).toList();
        if (fits(prefixes, scope, width)) return prefixes;
        var narrow = days.stream().map(day -> day.getDisplayName(TextStyle.NARROW, scope.locale())).toList();
        if (fits(narrow, scope, width)) return narrow;
        return List.of("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su");
    }

    private static boolean fits(List<String> names, BuildScope scope, int width) {
        return Set.copyOf(names).size() == 7 && names.stream().allMatch(name ->
                !name.isBlank() && scope.width(Text.plain(name), FontSize.BODY, false) <= width);
    }

    private static String prefix(String name) {
        return name.substring(0, name.offsetByCodePoints(0, Math.min(2, name.codePointCount(0, name.length()))));
    }

    private String describe(LocalDate date, BuildScope scope) {
        String name = date + " " + date.getDayOfWeek().getDisplayName(TextStyle.SHORT, scope.locale());
        if (date.equals(today)) name += " " + translated(scope, MessageKey.of("ultitools", "ui.date_picker.today"), "Today");
        if (date.equals(selected)) name += " " + translated(scope, MessageKey.of("ultitools", "ui.date_picker.selected"), "Selected");
        if (!enabled(date)) name += " " + translated(scope, MessageKey.of("ultitools", "ui.date_picker.unavailable"), "Unavailable");
        return name;
    }

    /** At most 120 pixels high. Narrow columns are rejected before day labels can overlap.
     * @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        int pitch = scope.width() / 7;
        if (pitch < 16) throw new IllegalArgumentException("DatePicker needs at least 112 pixels");
        int left = (scope.width() - 7 * pitch) / 2;
        var layers = new ArrayList<Node.At<A>>();
        var theme = scope.theme();
        LocalDate first = cursor.withDayOfMonth(1);
        LocalDate last = cursor.withDayOfMonth(cursor.lengthOfMonth());
        layers.add(new Node.At<>(left, 0, monthButton(theme, pitch, first, true, scope)));
        layers.add(new Node.At<>(left + pitch, 0, cell(5 * pitch, heading(scope, pitch), theme.text(), true, null, null)));
        layers.add(new Node.At<>(left + 6 * pitch, 0, monthButton(theme, pitch, last, false, scope)));
        var labels = weekdays(scope, pitch - 2);
        for (int i = 0; i < 7; i++) {
            layers.add(new Node.At<>(left + i * pitch, PITCH,
                    cell(pitch, labels.get(weekStart.plus(i).ordinal()), theme.muted(), false, null, null)));
        }
        int offset = column(first);
        for (int i = 0; i < cursor.lengthOfMonth(); i++) {
            int slot = offset + i;
            layers.add(new Node.At<>(left + slot % 7 * pitch, HEADER + slot / 7 * PITCH,
                    day(theme, pitch, first.plusDays(i), scope)));
        }
        return new Node.Stack<>(scope.width(), HEADER + ((offset + cursor.lengthOfMonth() + 6) / 7) * PITCH, layers);
    }

    private Node<A> cell(int width, String value, int color, boolean bold, Integer fill, Integer border) {
        var style = Style.builder().width(width - 2).height(PITCH - 1).radius(3);
        if (fill != null) style.fill(fill);
        if (border != null) style.border(border);
        Node<A> label = new Node.Label<>(Text.plain(value), FontSize.BODY, color, bold, Node.Overflow.ELLIPSIS);
        return Node.box(style.build(), new Node.Align<>(Alignment.CENTER, Alignment.CENTER, label));
    }

    private Node<A> day(Theme theme, int pitch, LocalDate date, BuildScope scope) {
        boolean active = enabled(date);
        boolean chosen = date.equals(selected);
        int color = !active ? theme.muted() : chosen ? theme.surface() : theme.text();
        Integer fill = active && chosen ? theme.accent() : null;
        Integer border = date.equals(today) ? theme.info() : null;
        Node<A> node = cell(pitch, Integer.toString(date.getDayOfMonth()), color, chosen, fill, border);
        return active ? target(describe(date, scope), pick.apply(date), node) : node;
    }

    private Node<A> monthButton(Theme theme, int pitch, LocalDate edge, boolean back, BuildScope scope) {
        boolean active = back ? edge.isAfter(min) : edge.isBefore(max);
        String symbol = back ? "<" : ">";
        if (!active) return cell(pitch, symbol, theme.muted(), true, null, null);
        Node<A> arrow = cell(pitch, symbol, theme.accent(), true, theme.surface(), theme.border());
        String name = monthName(scope, back);
        return target(name, browse.apply(edge.plusDays(back ? -1 : 1)), arrow);
    }

    private Node<A> target(String name, A action, Node<A> child) {
        Text text = Text.plain(name);
        return new Node.Target<>(text, Objects.requireNonNull(action), text, null, child);
    }

    /** Show one week clipped to the month, with links across both week and month boundaries.
     * @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        int start = Math.max(1, cursor.getDayOfMonth() - column(cursor));
        int end = Math.min(cursor.lengthOfMonth(), cursor.getDayOfMonth() + 6 - column(cursor));
        LocalDate first = cursor.withDayOfMonth(start);
        LocalDate last = cursor.withDayOfMonth(end);
        List<Node<A>> rows = new ArrayList<>();
        rows.add(Node.text(Text.plain(title(scope))));
        for (int n = start; n <= end; n++) {
            LocalDate date = cursor.withDayOfMonth(n);
            String name = describe(date, scope);
            Node<A> label = Node.text(Text.plain(name));
            rows.add(enabled(date) ? target(name, pick.apply(date), label) : label);
        }
        if (first.isAfter(min)) rows.add(link(first.minusDays(1), "<"));
        if (last.isBefore(max)) rows.add(link(last.plusDays(1), ">"));
        jumps(rows, scope, 1);
        if (min.getYear() < max.getYear() && min.plusYears(1).isBefore(max)) jumps(rows, scope, 12);
        return Node.column(1, rows);
    }

    private static String monthName(BuildScope scope, boolean back) {
        return back ? translated(scope, MessageKey.of("ultitools", "ui.date_picker.previous_month"), "Previous month")
                : translated(scope, MessageKey.of("ultitools", "ui.date_picker.next_month"), "Next month");
    }

    private void jumps(List<Node<A>> rows, BuildScope scope, int months) {
        long current = cursor.getLong(ChronoField.PROLEPTIC_MONTH);
        long before = current - min.getLong(ChronoField.PROLEPTIC_MONTH);
        long after = max.getLong(ChronoField.PROLEPTIC_MONTH) - current;
        if (before > 0) rows.add(link(before < months ? min : cursor.minusMonths(months),
                months == 1 ? monthName(scope, true) : translated(scope, MessageKey.of("ultitools", "ui.date_picker.previous_year"), "Previous year")));
        if (after > 0) rows.add(link(after < months ? max : cursor.plusMonths(months),
                months == 1 ? monthName(scope, false) : translated(scope, MessageKey.of("ultitools", "ui.date_picker.next_year"), "Next year")));
    }

    private Node<A> link(LocalDate destination, String label) {
        LocalDate date = destination.isBefore(min) ? min : destination.isAfter(max) ? max : destination;
        String name = label + " " + date;
        return target(name, browse.apply(date), Node.text(Text.plain(name)));
    }
}
