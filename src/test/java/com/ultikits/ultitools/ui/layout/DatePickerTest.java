package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import java.time.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DatePickerTest {
    private static final LocalDate FIRST = LocalDate.of(2024, 9, 1);
    private static final BuildScope EN = BuildScope.of(Theme.LIGHT, 288, Locale.ENGLISH,
            (runs, size) -> runs.stream().mapToInt(r -> r.text().length() * 6).sum(),
            t -> t instanceof Text.Translated tr ? Component.text(tr.key().translationKey())
                    : ((Text.Literal) t).component());

    private static String content(DrawCommand.Line line) {
        return line.runs().stream().map(DrawCommand.Run::text).collect(java.util.stream.Collectors.joining());
    }

    private static String read(Text text) {
        if (text instanceof Text.Translated) return "";
        return PlainTextComponentSerializer.plainText().serialize(((Text.Literal) text).component());
    }

    private static DatePicker<String> picker(LocalDate cursor, DayOfWeek start) {
        return DatePicker.builder(cursor, d -> "pick " + d, d -> "move " + d).weekStart(start)
                .today(FIRST).selected(FIRST.plusDays(1)).min(FIRST.minusYears(1))
                .max(FIRST.plusMonths(1)).disabled(Set.of(FIRST.plusDays(2))).build();
    }

    @Test void leapDayAndMonthBounds() {
        var leap = LocalDate.of(2024, 2, 29);
        var picker = DatePicker.builder(leap, LocalDate::toString, d -> "move").weekStart(DayOfWeek.SUNDAY)
                .min(leap.minusDays(2)).max(leap).disabled(Set.of(leap.minusDays(1))).build();
        assertEquals(List.of("2024-02-27", "2024-02-29"), actions(picker.build(EN)));
        assertEquals(List.of("2024-02-27", "2024-02-29"), actions(picker.buildPlain(EN)));
    }

    private static List<String> actions(Node<String> node) {
        if (node instanceof Node.Target<String> t) {
            assertFalse(read(t.name()).isBlank());
            return List.of(t.action());
        }
        if (node instanceof Node.Stack<String> stack)
            return stack.layers().stream().flatMap(a -> actions(a.child()).stream()).toList();
        if (node instanceof Node.Flow<String> flow)
            return flow.children().stream().flatMap(child -> actions(child).stream()).toList();
        return List.of();
    }

    @Test void plainPagesReachEveryAvailableDateAndCrossMonths() {
        LocalDate cursor = FIRST;
        List<String> picks = new ArrayList<>();
        for (int week = 0; week < 6; week++) {
            var page = actions(picker(cursor, DayOfWeek.MONDAY).buildPlain(EN));
            int back = page.indexOf("move " + cursor.minusDays(1));
            assertTrue(back > 0 && back <= 7);
            picks.addAll(page.stream().filter(s -> s.startsWith("pick")).toList());
            cursor = LocalDate.parse(page.get(back + 1).substring(5));
        }
        assertEquals(FIRST.plusMonths(1), cursor);
        assertEquals(FIRST.datesUntil(cursor).filter(d -> !d.equals(FIRST.plusDays(2)))
                .map(d -> "pick " + d).toList(), picks);
        assertEquals(List.of("pick 2024-10-01", "move 2024-09-30", "move 2024-09-01", "move 2023-10-01"),
                actions(picker(cursor, DayOfWeek.MONDAY).buildPlain(EN)));
    }

    @Test void plainJumpsFollowDatesAndClampToBounds() {
        var page = actions(picker(FIRST, DayOfWeek.MONDAY).buildPlain(EN));
        assertEquals(List.of("pick 2024-09-01", "move 2024-08-31", "move 2024-09-02",
                "move 2024-08-01", "move 2024-10-01", "move 2023-09-01", "move 2024-10-01"), page);
    }

    @Test void customButtonWinsAndMissingKeyUsesEnglish() {
        var scope = BuildScope.of(Theme.LIGHT, 288, Locale.ENGLISH, EN.measure(),
                t -> t instanceof Text.Translated tr && tr.key().path().endsWith(".next_month")
                        ? Component.text("Forward") : EN.resolve().apply(t));
        var drawing = Drawing.record(picker(FIRST, DayOfWeek.MONDAY), scope, 120);
        assertEquals("Forward", read(hit(drawing, "move 2024-10-01").name()));
        assertEquals("Previous month", read(hit(drawing, "move 2024-08-31").name()));
    }

    @Test void plainMonthAndYearRoundTripKeepsSelection() {
        LocalDate selected = FIRST.plusDays(1);
        LocalDate cursor = selected;
        for (String label : List.of("Next month", "Next year", "Previous year", "Previous month")) {
            var picker = DatePicker.builder(cursor, d -> "pick " + d, d -> "move " + d).selected(selected).build();
            var page = (Node.Flow<String>) picker.buildPlain(EN);
            var jump = page.children().stream().filter(n -> n instanceof Node.Target<String> t
                    && read(t.name()).startsWith(label + " ")).map(n -> (Node.Target<String>) n).findFirst().orElseThrow();
            int months = label.endsWith("year") ? 12 : 1;
            cursor = cursor.plusMonths(label.startsWith("Next") ? months : -months);
            assertEquals("move " + cursor, jump.action());
        }
        assertEquals(selected, cursor);
        var page = (Node.Flow<String>) picker(cursor, DayOfWeek.MONDAY).buildPlain(EN);
        assertTrue(page.children().stream().anyMatch(n -> n instanceof Node.Target<String> t
                && t.action().equals("pick " + selected) && read(t.name()).endsWith(" Selected")));
    }

    @Test void weekdayHeadingsAreDistinctAndFitEveryLocale() {
        var dates = picker(FIRST, DayOfWeek.MONDAY);
        for (Locale locale : Locale.getAvailableLocales()) {
            var scope = BuildScope.of(Theme.LIGHT, 112, locale, EN.measure(), EN.resolve());
            var drawing = Drawing.record(dates, scope, 120);
            var headings = drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                    .map(DrawCommand.Line.class::cast).filter(line -> line.y() == 18).toList();
            assertEquals(7, headings.size(), locale::toString);
            assertEquals(7, headings.stream().map(DatePickerTest::content).distinct().count(), locale::toString);
            for (var line : headings) {
                String label = content(line);
                assertFalse(label.isBlank() || label.contains("…"), locale::toString);
                assertTrue(scope.width(Text.plain(label), FontSize.BODY, false) <= 14, locale::toString);
            }
        }
    }

    @Test void plainAndHoverKeepFullVietnameseWeekday() {
        var scope = BuildScope.of(Theme.LIGHT, 112, Locale.forLanguageTag("vi-VN"), EN.measure(), EN.resolve());
        var dates = picker(FIRST.plusDays(1), DayOfWeek.MONDAY);
        String name = "2024-09-02 Th 2 Selected";
        assertEquals(name, read(hit(Drawing.record(dates, scope, 120), "pick 2024-09-02").name()));
        var page = (Node.Flow<String>) dates.buildPlain(scope);
        assertTrue(page.children().stream().anyMatch(n -> n instanceof Node.Target<String> t && read(t.name()).equals(name)));
    }

    @Test void nextMonthClampsWithinDestinationMonth() {
        var dates = DatePicker.builder(LocalDate.of(2024, 10, 20), LocalDate::toString, d -> "move " + d)
                .max(LocalDate.of(2024, 11, 5)).min(FIRST).build();
        var page = actions(dates.buildPlain(EN));
        assertTrue(page.contains("move 2024-11-05"));
        assertFalse(page.contains("move 2024-11-20"));
    }

    @Test void viewerLocaleAndBlankTranslation() {
        var scope = BuildScope.of(Theme.LIGHT, 288, Locale.JAPAN, EN.measure(),
                t -> t instanceof Text.Translated ? Component.text(" ") : EN.resolve().apply(t));
        var drawing = Drawing.record(picker(FIRST, DayOfWeek.MONDAY), scope, 120);
        assertEquals("2024-09-01 日 Today", read(hit(drawing, "pick 2024-09-01").name()));
        assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Line l
                && content(l).equals("2024年9月")));
    }

    @Test void rangeAndWidthAreChecked() {
        assertEquals(actions(picker(FIRST.plusMonths(1), DayOfWeek.SUNDAY).build(EN)),
                actions(picker(FIRST.plusMonths(2), DayOfWeek.SUNDAY).build(EN)));
        assertThrows(IllegalArgumentException.class, () -> DatePicker.builder(FIRST, null, null)
                .min(FIRST).max(FIRST.minusDays(1)).build());
        var tiny = BuildScope.of(Theme.DARK, 111, Locale.CHINA, EN.measure(), EN.resolve());
        var dates = picker(FIRST, DayOfWeek.SUNDAY);
        assertThrows(IllegalArgumentException.class, () -> dates.build(tiny));
        assertTrue(actions(dates.buildPlain(tiny)).contains("pick 2024-09-01"));
    }

    @Test void sixRowsAndFooterFitPanel() {
        Layout<String> page = Layout.<String>builder(Text.plain("Booking"))
                .root(picker(FIRST, DayOfWeek.MONDAY)).footer(Controls.button(Text.plain("Done"), "done")).build();
        var drawing = Drawing.layout(page, EN.locale(), EN.measure(), EN.resolve());
        assertTrue(drawing.actions().containsAll(List.of("pick 2024-09-30", "done")));
        assertEquals(14 + 120 + 4 + 14, drawing.height());
        assertEquals(119, hit(drawing, "pick 2024-09-30").rect().y());
        assertEquals(138, hit(drawing, "done").rect().y());
        inside(drawing, 288, 162);
    }

    private static DrawCommand.Hit hit(Drawing<String> drawing, String action) {
        return drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast)
                .filter(h -> h.actionId() != null && action.equals(drawing.actions().get(h.actionId()))).findFirst().orElseThrow();
    }

    @Test void minimumWidthKeepsLocalizedLabelsAndAllThirtyDates() {
        for (Locale locale : List.of(Locale.CHINA, Locale.ENGLISH)) {
            boolean zh = locale.equals(Locale.CHINA);
            var messages = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                    new java.io.File("src/main/resources/messages/" + locale.getLanguage() + ".yml"));
            var scope = BuildScope.of(Theme.DARK, 112, locale, EN.measure(),
                    t -> t instanceof Text.Translated tr ? Component.text(messages.getString(tr.key().path()))
                            : EN.resolve().apply(t));
            var drawing = Drawing.record(picker(FIRST, DayOfWeek.MONDAY), scope, 120);
            assertEquals(120, drawing.height());
            inside(drawing, 112, 120);
            var labels = drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                    .map(DrawCommand.Line.class::cast).map(DatePickerTest::content).toList();
            assertTrue(labels.contains(zh ? "2024年9月" : "9/2024"));
            assertTrue(labels.containsAll(zh ? List.of("周一", "周二", "周三", "周四", "周五", "周六", "周日")
                    : List.of("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")));
            for (int n = 1; n <= 30; n++) assertTrue(labels.contains(Integer.toString(n)));
            assertEquals(zh ? "上月" : "Previous month", read(hit(drawing, "move 2024-08-31").name()));
            assertEquals(zh ? "下月" : "Next month", read(hit(drawing, "move 2024-10-01").name()));
            assertEquals(zh ? "2024-09-01 周日 今天" : "2024-09-01 Sun Today",
                    read(hit(drawing, "pick 2024-09-01").name()));
            assertEquals(zh ? "2024-09-02 周一 已选" : "2024-09-02 Mon Selected",
                    read(hit(drawing, "pick 2024-09-02").name()));
        }
    }

    @Test void datesStayCenteredUnderWeekdaysAcrossAllRows() {
        for (var start : List.of(DayOfWeek.MONDAY, DayOfWeek.SUNDAY)) {
            boolean monday = start == DayOfWeek.MONDAY;
            var scope = BuildScope.of(Theme.LIGHT, 288, monday ? Locale.ENGLISH : Locale.CHINA,
                    EN.measure(), EN.resolve());
            var drawing = Drawing.record(picker(FIRST, start), scope, 120);
            inside(drawing, 288, 120);
            assertEquals(31, drawing.actions().size());
            assertFalse(drawing.actions().contains("pick 2024-09-03"));
            assertTrue(drawing.actions().containsAll(List.of("move 2024-08-31", "move 2024-10-01")));
            Map<String, DrawCommand.Line> lines = new HashMap<>();
            for (var command : drawing.commands()) {
                if (command instanceof DrawCommand.Line line) lines.put(content(line), line);
                if (command instanceof DrawCommand.Hit hit) assertFalse(read(hit.name()).isBlank());
            }
            assertTrue(lines.containsKey(monday ? "September 2024" : "2024年9月"));
            assertEquals(19, center(lines.get(monday ? "Mon" : "周日")));
            for (int i = 0; i < 30; i++) {
                int slot = i + (monday ? 6 : 0);
                var line = lines.get(Integer.toString(i + 1));
                assertEquals(19 + slot % 7 * 41, center(line));
                assertEquals(33 + slot / 7 * 15, line.y());
            }
            assertEquals(Theme.LIGHT.muted(), lines.get("3").runs().getFirst().color());
            assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Box b
                    && Objects.equals(b.border(), Theme.LIGHT.info()) && b.rect().y() == 30));
            assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Box b
                    && Objects.equals(b.fill(), Theme.LIGHT.accent()) && b.rect().x() == (monday ? 0 : 41)));
        }
    }

    private static int center(DrawCommand.Line line) {
        return line.x() + content(line).length() * 3;
    }

    @Test void narrowCalendarWithLongYearStaysInside() {
        var scope = BuildScope.of(Theme.DARK, 112, Locale.ENGLISH, EN.measure(), EN.resolve());
        var date = LocalDate.of(999999999, 9, 1);
        var picker = DatePicker.builder(date, LocalDate::toString, LocalDate::toString).min(date).build();
        var drawing = Drawing.record(picker, scope, 120);
        inside(drawing, 112, 120);
        assertTrue(drawing.actions().contains("+999999999-09-30"));
    }

    private static void inside(Drawing<?> drawing, int width, int height) {
        assertFalse(drawing.commands().isEmpty());
        for (var command : drawing.commands()) {
            Rect r = switch (command) {
                case DrawCommand.Line l -> new Rect(l.x(), l.y(), content(l).length() * 6, l.size().pixels());
                case DrawCommand.Box b -> b.rect();
                case DrawCommand.Hit h -> h.rect();
                default -> throw new AssertionError(command);
            };
            assertTrue(r.x() >= 0 && r.y() >= 0 && r.x() + r.width() <= width
                    && r.y() + r.height() <= height, command.toString());
        }
    }
}
