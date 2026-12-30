package com.ultikits.ultitools.ui.layout;

import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExternalDataViewsTest {
    private static final String API = "com.ultikits.ultitools.ui.layout";
    private static final String VIEWS = """
            import com.ultikits.ultitools.text.Text;
            import com.ultikits.ultitools.ui.UiIcon;
            import java.time.LocalDate;
            import java.util.List;
            import java.util.Set;
            public class Example extends %s {
                %s
                public static List<UiComponent<String>> views() {
                    var x = Text.plain("Example");
                    var badge = Badge.<String>of(x);
                    var trigger = GroupItem.of("a",x,"a");
                    ButtonGroup<CharSequence> buttons = ButtonGroup.of(List.of(trigger));
                    var section = Accordion.Section.of(trigger,Node.<String>text(x));
                    Accordion<CharSequence> sections = Accordion.of(List.of(section));
                    Accordion.Section<CharSequence> mixed = Accordion.Section.of(trigger,Node.<CharSequence>text(x));
                    var card = SelectCard.of(x, "go").selected(true).detail(x);
                    var sun = UiIcon.head(new java.util.UUID(0, 1));
                    var moon = UiIcon.head(new java.util.UUID(0, 2));
                    var date = LocalDate.of(2024, 2, 29);
                    var series = List.of(Chart.Entry.of(x,1,255), Chart.Entry.of(x,2,128));
                    return List.of(
                        Accordion.of(List.of(Accordion.Section.of(trigger,Node.text(x)))).expanded(Set.of("a")),
                        ButtonGroup.of(List.of(trigger)).single("a"),
                        badge, Card.<String>builder().content(badge).build(), Separator.horizontal(x),
                        Alert.<String>builder(x).action(x,"go").build(), EmptyState.<String>builder(x).build(),
                        Chart.<String>line(series).lineWidth(2), Chart.pie(series), Chart.<String>ring(series).innerDiameter(32), Skeleton.of(x), Spinner.of(x),
                        Controls.button(x, "click"), Controls.button(x, "click", com.ultikits.ultitools.ui.Tone.PRIMARY),
                        Controls.tabs(List.of(x,x), 0, Integer::toString),
                        Controls.radio(List.of(x,x), 0, Integer::toString),
                        Controls.pages(1, 2, Integer::toString),
                        Controls.stepper(x, 1, 0, 2, Integer::toString),
                        Controls.quantityBar(x, 1, 0, 2, Integer::toString),
                        Controls.checkbox(x, false, b -> b.toString()),
                        Controls.toggle(x, true, b -> b.toString())
                            .style(TogglePart.TRACK, (s, st) -> s.radius(0).fill(st.on() ? 255 : 128))
                            .style(TogglePart.THUMB, (s, st) -> s.radius(0)),
                        Controls.toggle(x, false, b -> b.toString())
                            .render(TogglePart.THUMB, ctx -> Node.icon(ctx.state().on() ? sun : moon, 8)),
                        SelectCard.<String>of(x,null).trailing(Controls.button(x,"view").style(ButtonPart.BODY,(b,v) -> b.width(0))).render(SelectCardPart.TRAILING,c -> Node.box(Style.builder().border(1).build(),c.content())),
                        card.layout(c -> c.wrapBody(c.get(SelectCardPart.LABEL))), SelectCard.list(List.of(card,card)),
                        PopupMenu.builder(x,List.of(card)).openAction("open").open(true).dismiss(x,"close").build(),
                        DatePicker.builder(date, LocalDate::toString, LocalDate::toString).selected(date).build(),
                        Table.<String>of(List.of(Table.Column.weighted(x,1)),
                            List.of(Table.Row.of(x,List.of(x),"pick",true)),x),
                        TreeList.of(List.of(TreeList.Entry.of("a",x,"open",List.of())),Set.of(),"a",1,5),
                        StepBar.of(List.of(x,x),1), ProgressBar.of(.75),
                        BarChart.of(List.of(BarChart.Bar.of(x,3))),
                        Tooltip.of(x,x,Node.text(x)), PixelArt.of(new int[][]{{1}},2,x));
                }
            }
            """;

    @Test void copiedViewsMatchBothEntryPoints(@TempDir Path root) throws Exception {
        var args = new ArrayList<>(List.of("-proc:none", "-classpath", System.getProperty("java.class.path"),
                "-d", root.toString()));
        var source = Path.of("src/main/java", API.replace('.', '/'));
        for (String pkg : List.of("reference", "modulecopy", "plugincopy")) {
            var dir = Files.createDirectory(root.resolve(pkg));
            String header = "package " + pkg + ";\nimport " + API + ".*;\n";
            if (!pkg.equals("reference")) {
                for (String name : List.of("Controls", "SelectionMarks", "TargetKeys", "DataLabels", "PopupMenu", "SelectCard", "Table", "DatePicker",
                        "GroupItem", "GroupSelection", "Accordion", "ButtonGroup", "AccordionPart", "ButtonGroupPart",
                        "DisplayFrame", "Badge", "Card", "Separator", "Alert", "EmptyState",
                        "BadgePart", "CardPart", "SeparatorPart", "AlertPart", "EmptyStatePart",
                        "TreeList", "StepBar", "ProgressBar", "BarChart", "Tooltip", "PixelArt", "Chart", "Skeleton", "Spinner",
                        "BarChartPart", "ChartPart", "DatePickerPart", "PopupMenuPart", "ProgressBarPart", "SelectCardPart",
                        "SkeletonPart", "SpinnerPart", "StepBarPart", "TablePart", "TooltipPart", "TreeListPart")) {
                    var file = source.resolve(name + ".java");
                    String copy = Files.readString(file).replace("package " + API + ";", header);
                    args.add(Files.writeString(dir.resolve(file.getFileName()), copy).toString());
                }
            }
            boolean plugin = pkg.equals("plugincopy");
            var code = VIEWS.formatted(plugin ? "org.bukkit.plugin.java.JavaPlugin"
                    : "com.ultikits.ultitools.abstracts.UltiToolsPlugin", plugin
                    ? "@Override public void onEnable() { com.ultikits.ultitools.api.UltiToolsAPI.connect(this); views(); }"
                    : "@Override public boolean registerSelf() { views(); return true; }");
            args.add(Files.writeString(dir.resolve("Example.java"), header + code).toString());
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));
        try (var loader = new URLClassLoader(new java.net.URL[]{root.toUri().toURL()}, getClass().getClassLoader())) {
            var expected = drawings(loader, "reference");
            assertEquals(expected, drawings(loader, "modulecopy"));
            assertEquals(expected, drawings(loader, "plugincopy"));
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Drawing<String>> drawings(ClassLoader loader, String pkg) throws Exception {
        var views = (List<UiComponent<String>>) loader.loadClass(pkg + ".Example").getMethod("views").invoke(null);
        var result = new ArrayList<Drawing<String>>();
        for (var view : views) {
            result.add(Drawing.record(view, DataPartsTest.S, 180));
            result.add(Drawing.record(view.buildPlain(DataPartsTest.S), DataPartsTest.S, 180));
        }
        return result;
    }
}
