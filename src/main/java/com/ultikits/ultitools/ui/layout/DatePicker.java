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
import java.util.function.BiFunction;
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
public final class DatePicker<A> extends DataComponent<A, DatePickerPart, LocalDate, DatePicker<A>> {
    private static final int GAP = 2;
    private final String key;
    private final Text hint;
    private final LocalDate cursor;
    private final LocalDate today;
    private final LocalDate selected;
    private final LocalDate min;
    private final LocalDate max;
    private final DayOfWeek weekStart;
    private final Set<LocalDate> disabled;
    private final Function<LocalDate, A> pick;
    private final Function<LocalDate, A> browse;

    /** A null pick or browse action disables that operation. Weeks start on Monday by default.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Builder<A> builder(LocalDate cursor, @Nullable Function<LocalDate, A> pick, @Nullable Function<LocalDate, A> browse) {
        return new Builder<>(cursor, pick, browse);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<A> {
        private final LocalDate cursor;
        private final Function<LocalDate, A> pick;
        private final Function<LocalDate, A> browse;
        private String key;
        private Text hint;
        private LocalDate today;
        private LocalDate selected;
        private LocalDate min = LocalDate.MIN;
        private LocalDate max = LocalDate.MAX;
        private DayOfWeek weekStart = DayOfWeek.MONDAY;
        private Set<LocalDate> disabled = Set.of();

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> key(String value) { key = TargetKeys.checkedKey(value); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> hint(Text value) { hint = value; return this; }

        private Builder(LocalDate cursor, @Nullable Function<LocalDate, A> pick, @Nullable Function<LocalDate, A> browse) {
            this.cursor = Objects.requireNonNull(cursor);
            this.pick = pick;
            this.browse = browse;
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
        /** The cursor clamps to the bounds and may be disabled.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public DatePicker<A> build() { return new DatePicker<>(this); }
    }

    private DatePicker(DatePicker<A> source, Edits<A, DatePickerPart, LocalDate> edits) {
        super(edits);
        key = source.key;
        hint = source.hint;
        cursor = source.cursor;
        today = source.today;
        selected = source.selected;
        min = source.min;
        max = source.max;
        weekStart = source.weekStart;
        disabled = source.disabled;
        pick = source.pick;
        browse = source.browse;
    }

    @Override protected DatePicker<A> copy(Edits<A, DatePickerPart, LocalDate> edits) {
        return new DatePicker<>(this, edits);
    }

    private DatePicker(Builder<A> b) {
        key = b.key;
        hint = b.hint;
        today = b.today;
        selected = b.selected;
        min = b.min;
        max = b.max;
        weekStart = b.weekStart;
        pick = b.pick;
        browse = b.browse;
        disabled = Set.copyOf(b.disabled);
        if (min.isAfter(max)) throw new IllegalArgumentException("DatePicker minimum exceeds maximum");
        cursor = b.cursor.isBefore(min) ? min : b.cursor.isAfter(max) ? max : b.cursor;
    }

    private int column(LocalDate date) {
        return Math.floorMod(date.getDayOfWeek().getValue() - weekStart.getValue(), 7);
    }

    private boolean enabled(LocalDate date) {
        return pick != null && !date.isBefore(min) && !date.isAfter(max) && !disabled.contains(date);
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
        if (scope.width(Text.plain(full), FontSize.BODY, true) <= 5 * pitch - GAP) return full;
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
    protected PartComponent<A, DatePickerPart, ItemState<LocalDate>> defaults() {
        return PartComponent.<A, DatePickerPart, ItemState<LocalDate>>builder("DatePicker").arrangeable().repeated().group(DatePickerPart.WEEKDAY)
                .plain(this::defaultPlain).packed((scope, parts) -> packed(scope, parts, parts.group(DatePickerPart.WEEKDAY))).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, DatePickerPart, ItemState<LocalDate>> parts,
                           BiFunction<BuildScope, List<Node<A>>, Node<A>> change) {
        int pitch = Math.max(16, scope.defaultWidth() / 7);
        if (change == null && !parts.rearranges() && scope.width() < 112) throw new IllegalArgumentException("DatePicker needs at least 112 pixels");
        var theme = scope.theme();
        LocalDate first = cursor.withDayOfMonth(1);
        LocalDate last = cursor.withDayOfMonth(cursor.lengthOfMonth());
        var previous = arrow(scope, parts, pitch, first, true);
        var title = cell(scope, parts, DatePickerPart.TITLE, ItemState.builder(cursor).build(),
                heading(scope, pitch), defaults(5 * pitch, theme.text()).bold(true));
        var next = arrow(scope, parts, pitch, last, false);
        var labels = weekdays(scope, pitch - GAP);
        var weekdays = new ArrayList<Cell<A>>();
        int offset = column(first);
        for (int i = 0; i < 7; i++) {
            var date = first.plusDays(Math.floorMod(i - offset, 7));
            weekdays.add(cell(scope, parts, DatePickerPart.WEEKDAY, ItemState.builder(date).column(i).build(),
                    labels.get(weekStart.plus(i).ordinal()), defaults(pitch, theme.muted())));
        }
        var items = new ArrayList<Node<A>>();
        for (int i = 0; i < cursor.lengthOfMonth(); i++) {
            int index = i;
            items.add((UiComponent<A>) local -> day(local, parts, first, offset, index, local.width(), true).node);
        }
        var names = change == null ? grid(scope, weekdays, 0, pitch)
                : change.apply(scope, weekdays.stream().map(Cell::node).toList());
        var dates = parts.arrangeItems(scope, true, items, () -> {
            var days = new ArrayList<Cell<A>>();
            for (int i = 0; i < items.size(); i++) days.add(day(scope, parts, first, offset, i, pitch - GAP, false));
            return grid(scope, days, offset, pitch);
        });
        return parts.arrange(scope, ItemState.builder(cursor).build(), true, java.util.Map.of(DatePickerPart.PREVIOUS, previous.node, DatePickerPart.TITLE, title.node,
                DatePickerPart.NEXT, next.node, DatePickerPart.WEEKDAY, names, DatePickerPart.DAY, dates),
                () -> Node.column(0, grid(scope, List.of(previous, title, next), 0, pitch), names, dates));
    }

    private Cell<A> day(BuildScope scope, PartComponent<A, DatePickerPart, ItemState<LocalDate>> parts,
                        LocalDate first, int offset, int i, int width, boolean custom) {
        var theme = scope.theme();
        LocalDate date = first.plusDays(i);
        var state = ItemState.builder(date).index(i).row((offset + i) / 7).column((offset + i) % 7)
                .selected(date.equals(selected)).clickable(true).enabled(enabled(date)).current(date.equals(today)).build();
        int ink = !state.enabled() ? theme.muted() : state.selected() ? theme.surface() : theme.text();
        var style = defaults(width + GAP, ink).bold(state.selected());
        if (state.enabled() && state.selected()) style.fill(theme.accent());
        if (state.current()) style.border(theme.info());
        if (custom) style.margin(0);
        var day = cell(scope, parts, DatePickerPart.DAY, state, Integer.toString(i + 1), style);
        return day.with(target(describe(date, scope), state.enabled() ? pick.apply(date) : null, day.node, date.toString()));
    }

    private static Style.Builder defaults(int pitch, int color) {
        return Style.builder().width(pitch - GAP).height(14).marginRight(GAP).marginBottom(1)
                .radius(3).textColor(color).fontSize(FontSize.BODY).bold(false);
    }

    private record Cell<A>(Node<A> node, Style style) {
        Cell<A> with(Node<A> child) { return new Cell<>(child, style); }
    }

    private Node<A> grid(BuildScope scope, List<Cell<A>> cells, int offset, int pitch) {
        var layers = new ArrayList<Node.At<A>>();
        int width = scope.defaultWidth() == 0 ? 7 * pitch : scope.defaultWidth();
        int left = Math.max(0, (width - 7 * pitch) / 2);
        int x = left + offset * pitch;
        int y = 0;
        int bottom = 0;
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0 && (i + offset) % 7 == 0) {
                x = left;
                y = bottom;
            }
            var item = cells.get(i);
            Style s = item.style;
            layers.add(Node.at(x + s.marginLeft(), y + s.marginTop(), item.node));
            x += s.marginLeft() + s.width() + s.marginRight();
            bottom = Math.max(bottom, y + s.marginTop() + s.height() + s.marginBottom());
        }
        return Node.stack(width, bottom, layers);
    }

    private Cell<A> cell(BuildScope scope, PartComponent<A, DatePickerPart, ItemState<LocalDate>> parts, DatePickerPart piece,
                         ItemState<LocalDate> state, String value, Style.Builder defaults) {
        Style style = parts.resolve(scope, piece, state, defaults.build());
        Node<A> label = Node.<A>text(Text.plain(value)).size(style.fontSize()).color(style.textColor()).bold(style.bold()).overflow(Node.Overflow.ELLIPSIS);
        Node<A> node = parts.resolvedPart(piece, state, state.enabled(), style.toBuilder().margin(0).fontSize(null).textColor(null).bold(null).build(),
                Node.align(Alignment.CENTER, Alignment.CENTER, label));
        return new Cell<>(Node.stack(style.width(), style.height(), List.of(Node.at(0, 0, node))), style);
    }

    private Cell<A> arrow(BuildScope scope, PartComponent<A, DatePickerPart, ItemState<LocalDate>> parts,
                          int pitch, LocalDate edge, boolean back) {
        boolean active = canBrowse(edge, back);
        var theme = scope.theme();
        var style = defaults(pitch, active ? theme.accent() : theme.muted()).bold(true);
        if (active) style.fill(theme.surface()).border(theme.border());
        var date = active ? edge.plusDays(back ? -1 : 1) : edge;
        var arrow = cell(scope, parts, back ? DatePickerPart.PREVIOUS : DatePickerPart.NEXT,
                ItemState.builder(date).clickable(true).enabled(active).build(), back ? "<" : ">", style);
        return arrow.with(target(monthName(scope, back), active ? browse.apply(date) : null, arrow.node, back ? "previous" : "next"));
    }

    private boolean canBrowse(LocalDate edge, boolean back) {
        return browse != null && (back ? edge.isAfter(min) : edge.isBefore(max));
    }

    private Node<A> target(String name, A action, Node<A> child, String suffix) {
        Text text = Text.plain(name);
        String id = key == null ? null : key + "." + suffix;
        if (action == null) return hint == null ? child : Node.hover(text, hint, child).key(id);
        return Node.target(text, action, child).hint(hint == null ? text : hint).key(id);
    }

    /** Show one week clipped to the month, with links across both week and month boundaries.
     * @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    protected Node<A> defaultPlain(BuildScope scope) {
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
            rows.add(target(name, enabled(date) ? pick.apply(date) : null, label, date.toString()));
        }
        if (browse == null) return Node.column(1, rows);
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
        return target(name, browse.apply(date), Node.text(Text.plain(name)), label);
    }
}
