package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.compat.NeedsSprites;
import com.ultikits.ultitools.stub.ObjectTexts;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import io.papermc.paper.registry.data.dialog.*;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import io.papermc.paper.registry.data.dialog.type.MultiActionType;
import static org.mockito.Mockito.*;
import java.io.*;
import java.util.zip.*;
import com.google.gson.*;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.*;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.format.*;
import static net.kyori.adventure.text.Component.text;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIf;

class PanelTest {
    private final PanelTheme theme = PanelTheme.read(Map.of(), message -> fail(message));
    private final PanelLayout layout = new PanelLayout(theme);
    private final Map<Character, Double> advances = new HashMap<>();
    private JsonObject language;

    @Test void wrapKeepsClosingPunctuationWithItsPredecessor() {
        for (char mark : "，。、；：？！）」』”’…".toCharArray()) {
            var lines = PanelText.read(text("甲乙丙" + mark), layout.widths()).wrap(27);
            assertEquals(List.of("甲乙", "丙" + mark), lines.stream().map(line -> visible(line.render())).toList());
        }
        var run = "甲乙丙" + "。".repeat(100);
        var lines = PanelText.read(text(run), layout.widths()).wrap(27);
        assertTrue(lines.stream().allMatch(line -> line.width() <= 27 && line.width() > 0));
        assertEquals(run, String.join("", lines.stream().map(line -> visible(line.render())).toList()));
    }

    @Test void reproducible() throws Exception {
        var pack = PanelPack.generate();
        assertArrayEquals(pack.bytes(), PanelPack.generate().bytes());
        assertTrue(pack.bytes().length <= 2_200_000); // Includes all registered feature assets.
        // Released digests are append-only. Bump VERSION before adding a new one.
        assertEquals(Map.of(1, "c070fc27494e37bbb5fc1a92311914810372ceb1",
                2, "bc3b3047b6bd4e665b6e66d605d3b9a1501ffd0a",
                3, "b5e680c809b622750a01c8aa710ed96a7cd4919f").get(PanelPack.VERSION), pack.sha1());
        assertArrayEquals(pack.bytes(), java.nio.file.Files.readAllBytes(java.nio.file.Path.of("target", PanelPack.FILE_NAME)));
    }

    private void loadPack() throws Exception {
        var entries = new HashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(PanelPack.generate().bytes()))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                assertTrue(entry.getName().equals("pack.mcmeta") || entry.getName().startsWith("assets/ultitools/"));
                assertEquals(entry.getName().endsWith(".ttf") || entry.getName().endsWith("/edges.json") || entry.getName().endsWith("/rim.json")
                        || entry.getName().matches(".*/i[0-9]+_[147][.]json")
                        ? ZipEntry.DEFLATED : ZipEntry.STORED, entry.getMethod());
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        language = JsonParser.parseString(new String(entries.get("assets/ultitools/lang/en_us.json"))).getAsJsonObject();
        var font = JsonParser.parseString(new String(entries.get("assets/ultitools/font/panel" + PanelPack.VERSION + ".json"))).getAsJsonObject();
        int bands = 0;
        for (var element : font.getAsJsonArray("providers")) {
            var p = element.getAsJsonObject();
            if (p.has("advances")) {
                p.getAsJsonObject("advances").entrySet().forEach(e -> advances.put(e.getKey().charAt(0), e.getValue().getAsDouble()));
            } else {
                var path = p.get("file").getAsString().replace("ultitools:", "assets/ultitools/textures/");
                var image = javax.imageio.ImageIO.read(new ByteArrayInputStream(entries.get(path)));
                int height = p.get("height").getAsInt();
                int scale = height / image.getHeight();
                assertEquals(height, image.getHeight()*scale);
                assertTrue(p.get("ascent").getAsInt() <= height, path);
                if (image.getWidth()*scale == 162 && height == 192) {
                    assertEquals(228, image.getRGB(0,0) >>> 24);
                    assertEquals(20-192*bands++, p.get("ascent").getAsInt());
                }
                advances.put(p.getAsJsonArray("chars").get(0).getAsString().charAt(0), image.getWidth()*scale+1.0);
            }
        }
        assertEquals(12, bands);
    }

    private String visible(Component value) {
        WindowFonts.check(value);
        var result = new StringBuilder();
        for (var c : value.iterable(ComponentIteratorType.DEPTH_FIRST)) {
            if (c instanceof TextComponent t) {
                assertFalse(t.content().codePoints().anyMatch(cp -> Character.getType(cp) == Character.PRIVATE_USE));
                result.append(t.content());
            } else if (c instanceof TranslatableComponent t) {
                assertEquals("", t.fallback());
                assertTrue(language.has(t.key()));
                assertEquals("ultitools:panel" + PanelPack.VERSION, t.font().asString());
                assertEquals(TextDecoration.State.FALSE, t.decoration(TextDecoration.BOLD));
                assertEquals(ShadowColor.none(), t.shadowColor());
            }
        }
        return result.toString();
    }

    private void measure(Component value, int width, boolean body) {
        double x = 0;
        double peak = 0;
        for (var c : value.iterable(ComponentIteratorType.DEPTH_FIRST)) {
            if (c instanceof TranslatableComponent t) {
                for (char glyph : language.get(t.key()).getAsString().toCharArray()) {
                    if (glyph == '\n') {
                        assertTrue(peak <= x);
                        assertEquals(width-8, x);
                        peak = x = 0;
                    }
                    else x += advances.get(glyph);
                    peak = Math.max(peak, x);
                    if (body) assertTrue(x <= width-8, "peak "+x+" limit "+(width-8));
                }
            } else if (ObjectTexts.isObject(c)) {
                x += 8;
            } else if (c instanceof TextComponent t && !t.content().isEmpty()) {
                if (t.content().equals("\n")) {
                    assertEquals(width-8, x);
                    assertTrue(peak <= x);
                    peak = x = 0;
                } else {
                    int left = body ? 4 : 8-width/2;
                    assertTrue(x >= left);
                    x += t.content().chars().map(layout.widths()).sum();
                    if (t.hasDecoration(TextDecoration.BOLD))
                        x += t.content().chars().mapToDouble(cp -> cp == '中' ? 0.5 : 1).sum();
                    peak = Math.max(peak, x);
                    assertTrue(x <= (body ? width-12 : width/2-8));
                }
            }
        }
        if (body) assertTrue(peak <= x);
        assertEquals(body ? width-8 : 0, x);
    }

    private double advance(TranslatableComponent part) {
        return language.get(part.key()).getAsString().chars().mapToDouble(code -> advances.get((char)code)).sum();
    }

    @Test void titleCentersTheSheetAndKeepsItsOwnWidth() throws Exception {
        loadPack();
        for (String name : List.of("A", "AA", "中", "中A", "中中", "A".repeat(36)+"i")) {
            var page = layout.layout(notice(text(name), new ButtonRole.Ack())).page();
            assertEquals(name, visible(page.title()));
            int width = PanelText.read(text(name).decorate(TextDecoration.BOLD), layout.widths()).halves();
            int even = (width+3)/4*2;
            var parts = page.title().children();
            assertEquals((even+30)/2-162, advance((TranslatableComponent)parts.getFirst()));
            assertEquals(0, advance((TranslatableComponent)parts.get(1)));
            assertEquals(0, advance((TranslatableComponent)parts.get(2)));
            double padding = 0;
            for (var part : page.title().iterable(ComponentIteratorType.DEPTH_FIRST))
                if (part instanceof TranslatableComponent translated) padding += advance(translated);
            assertEquals(even, width/2.0+padding);
            assertNull(page.body());
        }
    }

    @Test void styledButtonsIdentifyTheButtonStage() {
        for (var style : List.of(TextDecoration.STRIKETHROUGH,TextDecoration.ITALIC,TextDecoration.UNDERLINED)) {
            var button = new DialogModel.Button(text("Private").decorate(style),null,new ButtonRole.Ack());
            var model = new DialogModel(text("Title"),List.of(),List.of(),List.of(button),null,DialogModel.Kind.NOTICE,false);
            assertEquals("unsupported button or detail text",layout.layout(model).reason());
        }
    }

    @Test void nativeControlsWarnOncePerOwnerAndPart(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var warnings = new ArrayList<String>();
        var plain = notice(text("Title"),new ButtonRole.Ack());
        var combining = text("Private a\u0301");
        var button = new DialogModel.Button(combining,null,new ButtonRole.Ack());
        var body = new DialogModel(plain.title(),List.of(combining),List.of(),plain.buttons(),null,plain.kind(),false);
        var action = new DialogModel(plain.title(),List.of(),List.of(),List.of(button),null,plain.kind(),false);
        try (var panels = new PanelDelivery(dir,"7.15.2",warnings::add,mock(DialogPresenter.class),PanelPresenter::new,() -> {})) {
            for (var model : List.of(body,action,body,action)) {
                PanelDelivery.renderFor(panels,"Shop",() -> {
                    verifySend(model,mock(DialogInstancesProvider.class));
                    return null;
                });
            }
        }
        assertEquals(List.of(
                "Unsupported panel layout for Shop (unsupported body text). Using the default for this part. Use plain text within the slot or remove its custom style or renderer.",
                "Unsupported panel layout for Shop (unsupported button or detail text). Using the default for this part. Use plain text within the slot or remove its custom style or renderer."),
                warnings);
    }

    @Test void nativeControlsOnlyReplaceTitle() throws Exception {
        loadPack();
        var submit = notice(text("Form"), new ButtonRole.Submit());
        var unknown = notice(text("Title"), new ButtonRole.Ack());
        var combining = text("a\u0301");
        var button = new DialogModel.Button(combining, null, new ButtonRole.Ack());
        for (var model : List.of(submit,
                new DialogModel(unknown.title(),List.of(combining),List.of(),unknown.buttons(),null,unknown.kind(),false),
                new DialogModel(unknown.title(),List.of(),List.of(),List.of(button),null,unknown.kind(),false))) {
            var result = layout.layout(model);
            if (model == submit) assertNull(result.reason());
            else assertEquals(model.body().isEmpty() ? "unsupported button or detail text" : "unsupported body text",result.reason());
            assertNull(result.page());
            assertEquals(visible(model.title()),visible(result.nativeTitle()));
        }
    }

    @Test void bodySeparatesSummaryOnlyWhenContentFollows() throws Exception {
        loadPack();
        var model = notice(text("Menu"), new ButtonRole.Ack());
        for (boolean body : List.of(true,false)) {
            var menu = new DialogModel(model.title(), body ? List.of(text("Body")) : List.of(), List.of(),
                    Collections.nCopies(6, model.buttons().getFirst()),null,DialogModel.Kind.MULTI_ACTION,
                    false,null,text("Summary"),text("Status"),1, null);
            var page = layout.layout(menu).page();
            assertEquals("Status\nSummary"+(body ? "\n\nBody" : ""), visible(page.body()));
            measure(page.body(),page.width(),true);
            assertEquals(6,page.actions().size());
        }
    }

    @Test void randomGridsKeepActionsAndReadableText() throws Exception {
        loadPack();
        Random random = new Random(715);
        for (int trial = 0; trial < 180; trial++) {
            int cols = 1+trial%3;
            var buttons = new ArrayList<DialogModel.Button>();
            int size = 1+random.nextInt(60);
            for (int index = 0; index < size; index++) {
                buttons.add(new DialogModel.Button(text("中".repeat(1+random.nextInt(40))), text("hint"),
                        new ButtonRole.Pick(index), Tone.values()[index%6], index%2 == 0 ? UiIcon.head(new UUID(0,index)) : null,
                        text("x".repeat(1+random.nextInt(10)))));
            }
            var exit = new DialogModel.Button(text("Exit"), null, new ButtonRole.Cancel());
            String body = "Hello 世界 ".repeat(1+random.nextInt(50));
            var model = new DialogModel(text("Title"), List.of(text(body)), List.of(), buttons, exit,
                    DialogModel.Kind.MULTI_ACTION, false, null, text("Summary"), text("Status"), cols, null);
            var result = layout.layout(model);
            var page = result.page();
            assertNotNull(page, result.reason());
            assertEquals("StatusSummary"+body, visible(page.body()).replace("\n",""));
            measure(page.body(), page.width(), true);
            assertEquals(size, page.actions().size());
            assertEquals(cols, page.columns());
            assertSame(exit.role(), page.exit().role());
            assertEquals("Exit", visible(page.exit().label()));
            measure(page.exit().label(), page.exit().width(), false);
            verifyGrid(page, buttons, cols);
        }
    }

    private void verifyGrid(PanelLayout.Page page, List<DialogModel.Button> buttons, int cols) {
        int size = buttons.size();
        int right = 0;
        for (int index = 0; index < size; index++) {
            var action = page.actions().get(index);
            var button = buttons.get(index);
            assertSame(button.role(), action.role());
            int count = Math.min(cols, size-index+index%cols);
            int left = (PanelPack.WIDTH+2-count*(action.width()+2))/2 + index%cols*(action.width()+2);
            assertTrue(left >= 8 && (index%cols == 0 || left >= right+2));
            right = left+action.width();
            assertTrue(right <= PanelPack.WIDTH-8);
            assertEquals(List.of(286,142,94).get(cols-1), action.width());
            String label = visible(action.label());
            measure(action.label(), action.width(), false);
            String plain = visible(button.label())+" · "+visible(button.detail());
            if (label.contains("…")) assertEquals(plain+"\nhint", visible(action.tooltip()));
            else assertEquals(plain.replace(" · ", "  "), label.stripLeading());
        }
    }

    @NeedsSprites
    @Test void titleIconAndGridLimits() throws Exception {
        loadPack();
        var model = notice(text("A"), new ButtonRole.Ack());
        var head = UiIcon.head(new UUID(0,1));
        var small = new DialogModel(model.title(),List.of(),List.of(),model.buttons(),null,model.kind(),false,head,null,null,1, null);
        assertEquals(25-162, advance((TranslatableComponent)layout.layout(small).page().title().children().getFirst()));
        for (var large : List.of(
                new DialogModel(text("A".repeat(36)),List.of(),List.of(),model.buttons(),null,model.kind(),false,head,null,null,1, null),
                new DialogModel(model.title(),List.of(),List.of(),Collections.nCopies(61,model.buttons().getFirst()),
                        null,DialogModel.Kind.MULTI_ACTION,false),
                new DialogModel(model.title(),List.of(),List.of(),model.buttons(),null,model.kind(),false,null,null,null,4, null)))
            assertNotNull(layout.layout(large).reason());
    }

    @DisabledIf("com.ultikits.ultitools.compat.NeedsSprites$Server#sends")
    @Test void leavesOutAnIconTheServerCannotSend() throws Exception {
        loadPack();
        var model = notice(text("A"), new ButtonRole.Ack());
        var head = new DialogModel(model.title(),List.of(),List.of(),model.buttons(),null,model.kind(),false,
                UiIcon.head(new UUID(0,1)),null,null,1, null);
        var plain = new DialogModel(model.title(),List.of(),List.of(),model.buttons(),null,model.kind(),false,
                null,null,null,1, null);
        assertEquals(layout.layout(plain).page().title(), layout.layout(head).page().title());
        assertNull(PanelLayout.sprite("diamond"));
    }

    @Test void fiveLineDangerWithSymbols() throws Exception {
        loadPack();
        var no = new DialogModel.Button(text("No"),null,new ButtonRole.No());
        for (String title : List.of("确认强制恢复", "⚠ 确认强制恢复")) {
            var yes = new DialogModel.Button(text("Go"),null,new ButtonRole.Yes(),Tone.DANGER,null,null);
            var model = new DialogModel(text(title),Collections.nCopies(5,text("Warning")),List.of(),List.of(yes,no),null,
                    DialogModel.Kind.CONFIRMATION,false);
            var result = layout.layout(model);
            assertNotNull(result.page(),result.reason());
            assertEquals(title,visible(result.page().title()));
            assertEquals(5,visible(result.page().body()).lines().count());
            assertEquals(2,result.page().actions().size());
        }
    }

    @Test void symbolWidthsAndButtonDetail() throws Exception {
        loadPack();
        String marks = "⚠✔✖⭐❤→▶";
        assertArrayEquals(new int[]{10,7,8,8,8,8,7},marks.chars().map(layout.widths()).toArray());
        assertEquals(125,PanelText.read(text(marks).decorate(TextDecoration.BOLD),layout.widths()).halves());
        var button = new DialogModel.Button(text("✔ Yes"),null,new ButtonRole.Ack(),Tone.DEFAULT,null,text("→ ▶"));
        var result = layout.layout(new DialogModel(text("Title"),List.of(text(marks)),List.of(),List.of(button),null,
                DialogModel.Kind.NOTICE,false));
        assertEquals(marks,visible(result.page().body()));
        assertEquals("✔ Yes  → ▶",visible(result.page().actions().getFirst().label()));
    }

    @Test void failuresUseCategoriesWithoutEchoingExceptionMessages() {
        var plain = notice(text("Private"),new ButtonRole.Ack());
        var oversized = new DialogModel(plain.title(),Collections.nCopies(129,text("Private")),List.of(),
                plain.buttons(),null,plain.kind(),false);
        assertEquals("body exceeds layout limits",layout.layout(oversized).reason());
        assertEquals("unsupported title text",layout.layout(notice(text("Private§"),new ButtonRole.Ack())).reason());
        var broken = new PanelLayout(theme,cp -> { throw new IllegalArgumentException("Private"); });
        assertEquals("title does not fit",broken.layout(plain).reason());
    }

    @Test void unknownStandaloneCharacterStaysLocal() throws Exception {
        loadPack();
        var result = layout.layout(notice(text("Before\ufe45After⚠️😀"),new ButtonRole.Ack()));
        assertNotNull(result.page(),result.reason());
        assertEquals("Before□After⚠😀",visible(result.page().title()));
    }

    @Test void dangerUsesDistinctStatusFaceAndStripe() throws Exception {
        loadPack();
        assertEquals(15, theme.colors().size());
        var yes = new DialogModel.Button(text("Go"),null,new ButtonRole.Yes(),Tone.DANGER,null,null);
        var no = new DialogModel.Button(text("No"),null,new ButtonRole.No());
        var page = layout.layout(new DialogModel(text("Confirm"),List.of(),List.of(),List.of(yes,no),null,
                DialogModel.Kind.CONFIRMATION,false,null,null,text("Danger"),1, null)).page();
        assertEquals("Danger",visible(page.body()));
        var colors = new HashSet<TextColor>();
        for (var part : List.of(page.body(),page.actions().getFirst().label()))
            for (var child : part.iterable(ComponentIteratorType.DEPTH_FIRST)) colors.add(child.color());
        for (var key : List.of("danger-status","danger-button","danger")) assertTrue(colors.contains(theme.colors().get(key)));
    }

    @Test void unmeasurableTitleKeepsTheMessagePlate() {
        for (var title : List.<Component>of(Component.translatable("key"), Component.keybind("key.jump"),
                text("\ue002"), text("§a"), text("a\u0301"), text("X").append(Component.translatable("nested")))) {
            var model = notice(title, new ButtonRole.Ack());
            assertNull(layout.layout(model).page());
            var page = layout.messages(model,null).getFirst().page();
            assertEquals(title.shadowColor(ShadowColor.none()),page.title());
            assertNotNull(page.body());
        }
        assertNull(new PanelLayout(theme, cp -> { throw new IllegalArgumentException(); })
                .layout(notice(text("X"), new ButtonRole.Ack())).page());
    }

    private DialogModel notice(Component title, ButtonRole role) {
        return new DialogModel(title,List.of(),List.of(),
                List.of(new DialogModel.Button(text("OK"),null,role)),null,DialogModel.Kind.NOTICE,false);
    }

    @Test void titleLimitAndConfirmation() throws Exception {
        loadPack();
        var title = text("长".repeat(40));
        assertNull(layout.layout(notice(title, new ButtonRole.Ack())).page());
        var yes = new DialogModel.Button(text("Yes"),null,new ButtonRole.Yes());
        var no = new DialogModel.Button(text("No"),null,new ButtonRole.No());
        var confirm = layout.layout(new DialogModel(text("Confirm"),List.of(),List.of(),List.of(yes,no),null,
                DialogModel.Kind.CONFIRMATION,false)).page();
        assertFalse(confirm.escapeCloses());
        assertEquals(2,confirm.columns());
        assertEquals(List.of(yes.role(),no.role()),confirm.actions().stream().map(PanelLayout.Action::role).toList());
    }

    @Test void wrapsUsingFontWidths() {
        var widths = layout.widths();
        assertEquals(9, widths.applyAsInt('中'));
        assertEquals(8, widths.applyAsInt('한'));
        assertEquals(9, widths.applyAsInt('あ'));
        assertEquals(19, PanelText.read(text("中文").decorate(TextDecoration.BOLD), widths).width());
        assertEquals(7, PanelText.read(text("A").decorate(TextDecoration.BOLD), widths).width());
        var lines = PanelText.read(text("one two\n中日"), widths).wrap(24);
        assertEquals(List.of(22,16,18), lines.stream().map(PanelText::width).toList());
    }

    @Test void warnsAboutInvalidColorsAndContrast() {
        var warnings = new ArrayList<String>();
        var custom = PanelTheme.read(Map.of("primary","bad","panel","#ffffff"),warnings::add);
        assertEquals(theme.colors().get("primary"),custom.colors().get("primary"));
        assertEquals(0xffffff, custom.colors().get("panel").value());
        assertTrue(warnings.stream().anyMatch(s -> s.contains("primary")));
        assertTrue(warnings.stream().anyMatch(s -> s.contains("contrast")));
    }

    @NeedsSprites
    @Test void spriteAtlasAndMissingSprite() {
        assertTrue(PanelLayout.sprite("diamond").toString().contains("minecraft:items"));
        assertTrue(PanelLayout.sprite("stone").toString().contains("minecraft:blocks"));
        assertEquals(PanelLayout.sprite("chest_minecart"),PanelLayout.sprite("chest"));
        assertEquals(PanelLayout.sprite("barrier"),PanelLayout.sprite("future_material"));
        assertNull(PanelLayout.sprite("air"));
        for (String texture : List.of("compass_00", "clock_00", "crossbow_standby", "tnt_side", "barrel_side", "grass_block_side"))
            assertEquals(PanelLayout.sprite(texture), PanelLayout.sprite(texture.substring(0,texture.lastIndexOf('_'))));
    }

    @NeedsSprites
    @Test void fractionalBoldAndOptionalDecorations() throws Exception {
        loadPack();
        var bold = text("中〒中中").decorate(TextDecoration.BOLD);
        assertEquals(71, PanelText.read(bold, layout.widths()).halves());
        var hint = Component.translatable("block.minecraft.stone");
        var item = mock(UiIcon.Item.class);
        when(item.material()).thenReturn(org.bukkit.Material.CHEST);
        var button = new DialogModel.Button(bold, hint, new ButtonRole.Ack(), Tone.DEFAULT, item, text("é"));
        var page = layout.layout(new DialogModel(bold, List.of(text("“确定”——‘继续’　Café"), bold),
                List.of(), List.of(button), null, DialogModel.Kind.NOTICE, false, item, null, null, 1, null)).page();
        assertNotNull(page);
        assertEquals(286, page.width());
        measure(page.body(), page.width(), true);
        var action = page.actions().getFirst();
        assertEquals(hint.shadowColor(ShadowColor.none()), action.tooltip());
        assertEquals(" 中〒中中  é", visible(action.label()));
        assertTrue(action.label().children().contains(text("  ")));
        measure(action.label(), action.width(), false);
    }

    @Test void formPreservesInputAndNativeCallbacks() {
        var submit = new DialogModel.Button(text("Send"),null,new ButtonRole.Submit());
        var cancel = new DialogModel.Button(text("Cancel"),null,new ButtonRole.Cancel());
        var input = new DialogModel.Text("i0",text("Name"),"Boat",24,1);
        var model = new DialogModel(text("Form"),List.of(),List.of(input),List.of(submit,cancel),null,
                DialogModel.Kind.CONFIRMATION,false);
        var provider = mock(DialogInstancesProvider.class);
        var builder = mock(io.papermc.paper.registry.data.dialog.input.TextDialogInput.Builder.class, RETURNS_SELF);
        when(provider.textBuilder(eq("i0"), any())).thenReturn(builder);
        verifySend(model,provider);
        verify(provider).textBuilder("i0", input.label().shadowColor(ShadowColor.none()));
        verify(builder).initial("Boat");
        verify(builder).maxLength(24);
        verify(provider).confirmation(any(),any());
    }

    @Test void panelButtonsUseTheLayoutEvent() {
        var model = new DialogModel(text("Pick"), List.of(), List.of(), List.of(
                new DialogModel.Button(text("Choice"),null,new ButtonRole.Pick(0))),
                new DialogModel.Button(text("Exit"),null,new ButtonRole.Cancel()),
                DialogModel.Kind.MULTI_ACTION, false);
        verifySend(model,mock(DialogInstancesProvider.class));
    }

    @Test void noticeWithAndWithoutMeasuredBodySendsOnce() {
        var model = notice(text("Notice"),new ButtonRole.Ack());
        for (var body : List.of(text("Known"),text("a\u0301")))
            verifySend(new DialogModel(model.title(),List.of(body),List.of(),model.buttons(),null,model.kind(),true),
                    mock(DialogInstancesProvider.class));
    }

    private void verifySend(DialogModel model, DialogInstancesProvider provider) {
        var base = mock(DialogBase.Builder.class, RETURNS_SELF);
        var button = mock(ActionButton.Builder.class, RETURNS_SELF);
        var type = mock(MultiActionType.Builder.class, RETURNS_SELF);
        when(provider.dialogBaseBuilder(any())).thenReturn(base);
        when(provider.plainMessageDialogBody(any(),anyInt())).thenReturn(mock(io.papermc.paper.registry.data.dialog.body.PlainMessageDialogBody.class));
        when(provider.actionButtonBuilder(any())).thenReturn(button);
        when(provider.multiAction(anyList())).thenReturn(type);
        var ticket = mock(DialogTicket.class);
        var player = mock(org.bukkit.entity.Player.class);
        var dialog = mock(io.papermc.paper.dialog.Dialog.class);
        try (var factory = mockStatic(DialogInstancesProvider.class);
             var dialogs = mockStatic(io.papermc.paper.dialog.Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> io.papermc.paper.dialog.Dialog.create(any())).thenReturn(dialog);
            assertNull(new PanelPresenter(theme).tryShow(player, model, ticket));
        }
        verify(player).showDialog(dialog);
        verify(base).canCloseWithEscape(model.escapeCloses());
        verify(base).afterAction(DialogBase.DialogAfterAction.CLOSE);
        verify(provider, never()).register(any(), any());
        verify(provider, times(model.buttons().size() + (model.exit() == null ? 0 : 1)))
                .customClick(eq(LayoutHits.KEY), any());
    }
}
