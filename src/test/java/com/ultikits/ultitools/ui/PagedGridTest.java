package com.ultikits.ultitools.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import net.kyori.adventure.key.Key;
import org.junit.jupiter.api.Test;

class PagedGridTest {
    private static final ItemSpec ARROW = icon("arrow");
    private static final GridItem FILLER = GridItem.of(icon("glass"));
    private static final GridSlot PREVIOUS = GridSlot.of(2, 0);
    private static final GridSlot INDICATOR = GridSlot.of(2, 4);
    private static final GridSlot NEXT = GridSlot.of(2, 8);

    @Test void page_fillsTheAreaInRowMajorOrderAndKeepsTheFrameElsewhere() {
        PagedGrid<Integer> menu = menu(numbers(9));
        Grid first = menu.page(1);
        assertThat(menu.pages()).isEqualTo(3);
        assertThat(first.title()).isEqualTo(Text.plain("List"));
        assertThat(first.rows()).isEqualTo(3);
        assertThat(shown(first)).containsExactly("1", "2", "3", "4");
        assertThat(shown(menu.page(2))).containsExactly("5", "6", "7", "8");
        assertThat(shown(menu.page(3))).containsExactly("9", "glass", "glass", "glass");
        assertThat(first.item(GridSlot.of(0, 0))).contains(FILLER);
    }

    @Test void buttons_appearOnlyWhereThereIsAPageToTurnTo() {
        PagedGrid<Integer> menu = menu(numbers(9));
        assertThat(menu.page(1).item(PREVIOUS)).contains(FILLER);
        assertThat(menu.page(1).item(NEXT).orElseThrow().icon()).isEqualTo(ARROW);
        assertThat(menu.page(2).item(PREVIOUS).orElseThrow().icon()).isEqualTo(ARROW);
        assertThat(menu.page(2).item(NEXT).orElseThrow().icon()).isEqualTo(ARROW);
        assertThat(menu.page(3).item(PREVIOUS).orElseThrow().icon()).isEqualTo(ARROW);
        assertThat(menu.page(3).item(NEXT)).contains(FILLER);
    }

    @Test void indicator_receivesTheOneBasedPageAndThePageCount() {
        assertThat(name(menu(numbers(9)).page(2), INDICATOR)).isEqualTo("2of3");
        assertThat(name(menu(List.of()).page(1), INDICATOR)).isEqualTo("1of1");
    }

    @Test void pages_countsExactMultiplesAndTreatsAnEmptyListAsOnePage() {
        assertThat(menu(List.of()).pages()).isOne();
        assertThat(menu(numbers(1)).pages()).isOne();
        assertThat(menu(numbers(4)).pages()).isOne();
        assertThat(menu(numbers(5)).pages()).isEqualTo(2);
        assertThat(menu(numbers(8)).pages()).isEqualTo(2);
        Grid empty = menu(List.of()).page(1);
        assertThat(shown(empty)).containsOnly("glass");
        assertThat(empty.item(NEXT)).contains(FILLER);
        assertThat(empty.item(PREVIOUS)).contains(FILLER);
    }

    @Test void page_clampsNumbersOutsideTheList() {
        PagedGrid<Integer> menu = menu(numbers(9));
        for (int low : new int[] {0, -1, Integer.MIN_VALUE}) {
            assertThat(PagedGrid.pageOf(menu.page(low))).isOne();
        }
        for (int high : new int[] {4, Integer.MAX_VALUE}) {
            assertThat(PagedGrid.pageOf(menu.page(high))).isEqualTo(3);
        }
    }

    @Test void pageOf_reportsZeroForAGridThatNoPagedGridDrew() {
        assertThat(PagedGrid.pageOf(frame())).isZero();
        assertThat(PagedGrid.pageOf(menu(numbers(9)).page(2))).isEqualTo(2);
    }

    @Test void entries_areCopiedAndDrawnOnlyForTheRequestedPage() {
        List<Integer> source = new ArrayList<>(numbers(9));
        List<Integer> drawn = new ArrayList<>();
        PagedGrid<Integer> menu = PagedGrid.builder(frame(), source).area(1, 1, 2, 2).item(entry -> {
            drawn.add(entry);
            return GridItem.of(icon("e" + entry));
        }).build();
        source.clear();
        assertThat(drawn).isEmpty();
        menu.page(2);
        assertThat(drawn).containsExactly(5, 6, 7, 8);
    }

    @Test void buttonsAndIndicatorAreOptional() {
        Grid page = PagedGrid.builder(frame(), numbers(9)).area(1, 1, 2, 2).item(PagedGridTest::entry).build().page(2);
        assertThat(shown(page)).containsExactly("5", "6", "7", "8");
        assertThat(page.item(PREVIOUS)).contains(FILLER);
        assertThat(page.item(INDICATOR)).contains(FILLER);
        assertThat(page.item(NEXT)).contains(FILLER);
    }

    @Test void builder_rejectsAnAreaOrButtonOutsideTheFrame() {
        PagedGrid.Builder<Integer> builder = PagedGrid.builder(frame(), numbers(1));
        int[][] areas = {{0, 0, 0, 1}, {0, 0, 1, 0}, {-1, 0, 1, 1}, {0, -1, 1, 1}, {0, 8, 1, 2}, {2, 0, 2, 1},
            {0, 0, 7, 1}, {0, 0, Integer.MAX_VALUE, 1}, {0, 0, 1, Integer.MAX_VALUE}};
        for (int[] area : areas) {
            assertThatIllegalArgumentException().as(Arrays.toString(area))
                    .isThrownBy(() -> builder.area(area[0], area[1], area[2], area[3]));
        }
        GridSlot outside = GridSlot.of(3, 0);
        assertThatIllegalArgumentException().isThrownBy(() -> builder.previous(outside, ARROW));
        assertThatIllegalArgumentException().isThrownBy(() -> builder.next(outside, ARROW));
        assertThatIllegalArgumentException().isThrownBy(() -> builder.indicator(outside, (page, pages) -> ARROW));
    }

    @Test void build_rejectsSlotsUsedTwice() {
        assertThatIllegalArgumentException().isThrownBy(() -> complete().previous(GridSlot.of(1, 1), ARROW).build());
        assertThatIllegalArgumentException().isThrownBy(() -> complete().next(PREVIOUS, ARROW).build());
        assertThatIllegalArgumentException().isThrownBy(
                () -> complete().indicator(NEXT, (page, pages) -> ARROW).build());
    }

    @Test void build_requiresAnAreaAndAnItemFunction() {
        assertThatIllegalStateException().isThrownBy(
                () -> PagedGrid.builder(frame(), numbers(1)).item(PagedGridTest::entry).build());
        assertThatIllegalStateException().isThrownBy(
                () -> PagedGrid.builder(frame(), numbers(1)).area(0, 0, 1, 1).build());
    }

    @Test void builder_rejectsAPageAsItsFrame() {
        Grid page = menu(numbers(9)).page(1);
        assertThatIllegalArgumentException().isThrownBy(() -> PagedGrid.builder(page, numbers(1)));
    }

    @Test void builder_rejectsNulls() {
        assertThatNullPointerException().isThrownBy(() -> PagedGrid.builder(null, numbers(1)));
        assertThatNullPointerException().isThrownBy(() -> PagedGrid.builder(frame(), null));
        assertThatNullPointerException().isThrownBy(() -> PagedGrid.builder(frame(), Arrays.asList(1, null)));
        assertThatNullPointerException().isThrownBy(() -> complete().item(null));
        assertThatNullPointerException().isThrownBy(() -> complete().next(NEXT, null));
        assertThatNullPointerException().isThrownBy(() -> complete().indicator(INDICATOR, null));
        assertThatNullPointerException().isThrownBy(() -> complete().item(entry -> null).build().page(1));
    }

    private static PagedGrid<Integer> menu(List<Integer> entries) {
        return PagedGrid.builder(frame(), entries).area(1, 1, 2, 2).item(PagedGridTest::entry)
                .previous(PREVIOUS, ARROW).next(NEXT, ARROW)
                .indicator(INDICATOR, (page, pages) -> icon(page + "of" + pages)).build();
    }

    private static PagedGrid.Builder<Integer> complete() {
        return PagedGrid.builder(frame(), numbers(9)).area(1, 1, 2, 2).item(PagedGridTest::entry)
                .previous(PREVIOUS, ARROW).next(NEXT, ARROW);
    }

    private static Grid frame() {
        Grid.Builder builder = Grid.builder(Text.plain("List"), 3);
        IntStream.range(0, 27).forEach(index -> builder.set(GridSlot.ofIndex(index), FILLER));
        return builder.build();
    }

    private static GridItem entry(int number) { return GridItem.of(icon(Integer.toString(number))); }
    private static List<Integer> numbers(int count) { return IntStream.rangeClosed(1, count).boxed().toList(); }
    private static ItemSpec icon(String type) { return ItemSpec.builder(Key.key("minecraft", type)).build(); }
    private static String name(Grid grid, GridSlot slot) {
        return grid.item(slot).orElseThrow().icon().itemType().value();
    }
    private static List<String> shown(Grid grid) {
        return List.of(name(grid, GridSlot.of(1, 1)), name(grid, GridSlot.of(1, 2)),
                name(grid, GridSlot.of(2, 1)), name(grid, GridSlot.of(2, 2)));
    }
}
