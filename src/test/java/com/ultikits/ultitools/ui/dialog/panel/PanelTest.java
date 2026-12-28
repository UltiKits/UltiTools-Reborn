package com.ultikits.ultitools.ui.dialog.panel;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.action.DialogActionCallback;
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
        assertTrue(pack.bytes().length < 1_000_000);
        // Released digests are append-only. Bump VERSION before adding a new one.
        assertEquals(Map.of(1, "7faf19ec20e1f82d9515ae03cc8d9fac34a2ed6c").get(PanelPack.VERSION), pack.sha1());
        java.nio.file.Files.write(java.nio.file.Path.of("target", PanelPack.FILE_NAME), pack.bytes());
    }

    private void loadPack() throws Exception {
        var entries = new HashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(PanelPack.generate().bytes()))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                assertTrue(entry.getName().equals("pack.mcmeta") || entry.getName().startsWith("assets/ultitools/"));
                assertEquals(ZipEntry.STORED, entry.getMethod());
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        language = JsonParser.parseString(new String(entries.get("assets/ultitools/lang/en_us.json"))).getAsJsonObject();
        var font = JsonParser.parseString(new String(entries.get("assets/ultitools/font/panel" + PanelPack.VERSION + ".json"))).getAsJsonObject();
        for (var element : font.getAsJsonArray("providers")) {
            var p = element.getAsJsonObject();
            if (p.has("advances")) {
                p.getAsJsonObject("advances").entrySet().forEach(e -> advances.put(e.getKey().charAt(0), e.getValue().getAsDouble()));
            } else {
                var path = p.get("file").getAsString().replace("ultitools:", "assets/ultitools/textures/");
                var image = javax.imageio.ImageIO.read(new ByteArrayInputStream(entries.get(path)));
                assertEquals(p.get("height").getAsInt(), image.getHeight());
                advances.put(p.getAsJsonArray("chars").get(0).getAsString().charAt(0), image.getWidth()+1.0);
            }
        }
    }

    private String visible(Component value) {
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
            } else if (c instanceof ObjectComponent) {
                x += 8;
            } else if (c instanceof TextComponent t && !t.content().isEmpty()) {
                if (t.content().equals("\n")) {
                    assertEquals(width-8, x);
                    assertTrue(peak <= x);
                    peak = x = 0;
                } else {
                    int left = body ? 8 : 8-width/2;
                    assertTrue(x >= left);
                    x += t.content().chars().map(layout.widths()).sum();
                    if (t.hasDecoration(TextDecoration.BOLD))
                        x += t.content().chars().mapToDouble(cp -> cp == '中' ? 0.5 : 1).sum();
                    peak = Math.max(peak, x);
                    assertTrue(x <= (body ? width-16 : width/2-8));
                }
            }
        }
        if (body) assertTrue(peak <= x);
        assertEquals(body ? width-8 : 0, x);
    }

    @Test void randomGridsKeepActionsAndReadableText() throws Exception {
        loadPack();
        Random random = new Random(715);
        for (int trial = 0; trial < 180; trial++) {
            int cols = 1+trial%3;
            var buttons = new ArrayList<DialogModel.Button>();
            int n = 1+random.nextInt(60);
            for (int i = 0; i < n; i++) {
                buttons.add(new DialogModel.Button(text("中".repeat(1+random.nextInt(40))), text("hint"),
                        new ButtonRole.Pick(i), Tone.values()[i%6], i%2 == 0 ? UiIcon.head(new UUID(0,i)) : null,
                        text("x".repeat(1+random.nextInt(10)))));
            }
            var exit = new DialogModel.Button(text("Exit"), null, new ButtonRole.Cancel());
            String body = "Hello 世界 ".repeat(1+random.nextInt(50));
            var model = new DialogModel(text("Title"), List.of(text(body)), List.of(), buttons, exit,
                    DialogModel.Kind.MULTI_ACTION, false, null, text("Summary"), text("Status"), cols);
            var result = layout.layout(model);
            var page = result.page();
            assertNotNull(page, result.reason());
            assertEquals("TitleStatusSummary"+body, visible(page.body()).replace("\n",""));
            measure(page.body(), page.width(), true);
            assertEquals(n, page.actions().size());
            assertEquals(cols, page.columns());
            assertSame(exit.role(), page.exit().role());
            assertEquals("Exit", visible(page.exit().label()));
            measure(page.exit().label(), page.exit().width(), false);
            int right = 0;
            for (int i = 0; i < n; i++) {
                var a = page.actions().get(i);
                var b = buttons.get(i);
                assertSame(b.role(), a.role());
                int count = Math.min(cols, n-i+i%cols);
                int left = (PanelPack.WIDTH+2-count*(a.width()+2))/2 + i%cols*(a.width()+2);
                assertTrue(left >= 8 && (i%cols == 0 || left >= right+2));
                right = left+a.width();
                assertTrue(right <= PanelPack.WIDTH-8);
                var band = (TranslatableComponent) a.label().children().getFirst();
                var codes = language.get(band.key()).getAsString();
                assertEquals(i%cols == 0 ? -left : -1, advances.get(codes.charAt(0))+a.width()/2);
                String label = visible(a.label());
                measure(a.label(), a.width(), false);
                String plain = visible(b.label())+" · "+visible(b.detail());
                if (label.contains("…")) assertEquals(plain+"\nhint", visible(a.tooltip()));
                else assertEquals(plain, label.stripLeading());
            }
        }
    }

    @Test void plainFallbackBeforeAnySend() {
        var presenter = new PanelPresenter(theme);
        for (var title : List.<Component>of(Component.translatable("key"), Component.keybind("key.jump"),
                text("\ue002"), text("§a"), text("😀"), text("X").append(Component.translatable("nested")))) {
            var model = notice(title, new ButtonRole.Ack());
            assertNull(layout.layout(model).page());
            assertNotNull(presenter.tryShow(null, model, null));
        }
        assertEquals("form", presenter.tryShow(null, notice(text("Form"), new ButtonRole.Submit()), null));
        assertNull(new PanelLayout(theme, cp -> { throw new IllegalArgumentException(); })
                .layout(notice(text("X"), new ButtonRole.Ack())).page());
    }

    private DialogModel notice(Component title, ButtonRole role) {
        return new DialogModel(title,List.of(),List.of(),
                List.of(new DialogModel.Button(text("OK"),null,role)),null,DialogModel.Kind.NOTICE,false);
    }

    @Test void titleHoverAndConfirmation() throws Exception {
        loadPack();
        var title = text("长".repeat(40));
        var page = layout.layout(notice(title, new ButtonRole.Ack())).page();
        assertTrue(visible(page.body()).endsWith("…"));
        assertTrue(page.body().children().stream().anyMatch(c -> c.hoverEvent()!=null && title.equals(c.hoverEvent().value())));
        var yes = new DialogModel.Button(text("Yes"),null,new ButtonRole.Yes());
        var no = new DialogModel.Button(text("No"),null,new ButtonRole.No());
        var confirm = layout.layout(new DialogModel(title,List.of(),List.of(),List.of(yes,no),null,
                DialogModel.Kind.CONFIRMATION,false)).page();
        assertFalse(confirm.escapeCloses());
        assertEquals(2,confirm.columns());
        assertEquals(List.of(yes.role(),no.role()),confirm.actions().stream().map(PanelLayout.Action::role).toList());
    }

    @Test void wrapAndContrast() {
        var widths = layout.widths();
        assertEquals(9, widths.applyAsInt('中'));
        assertEquals(8, widths.applyAsInt('한'));
        assertEquals(9, widths.applyAsInt('あ'));
        assertEquals(19, PanelText.read(text("中文").decorate(TextDecoration.BOLD), widths).width());
        assertEquals(7, PanelText.read(text("A").decorate(TextDecoration.BOLD), widths).width());
        var lines = PanelText.read(text("one two\n中日"), widths).wrap(24);
        assertEquals(List.of(22,16,18), lines.stream().map(PanelText::width).toList());
        var warnings = new ArrayList<String>();
        var custom = PanelTheme.read(Map.of("primary","bad","panel","#ffffff"),warnings::add);
        assertEquals(theme.colors().get("primary"),custom.colors().get("primary"));
        assertEquals(0xffffff, custom.colors().get("panel").value());
        assertTrue(warnings.stream().anyMatch(s -> s.contains("primary")));
        assertTrue(warnings.stream().anyMatch(s -> s.contains("contrast")));
    }

    @Test void spriteAtlasAndMissingSprite() {
        assertTrue(PanelLayout.sprite("diamond").toString().contains("minecraft:items"));
        assertTrue(PanelLayout.sprite("stone").toString().contains("minecraft:blocks"));
        assertNull(PanelLayout.sprite("chest"));
    }

    @Test void fractionalBoldAndOptionalDecorations() throws Exception {
        loadPack();
        var bold = text("中〒中中").decorate(TextDecoration.BOLD);
        assertEquals(71, PanelText.read(bold, layout.widths()).halves());
        var hint = Component.translatable("block.minecraft.stone");
        var item = mock(UiIcon.Item.class);
        when(item.material()).thenReturn(org.bukkit.Material.CHEST);
        var button = new DialogModel.Button(bold, hint, new ButtonRole.Ack(), Tone.DEFAULT, item, text("é"));
        var page = layout.layout(new DialogModel(bold, List.of(text("“确定”——‘继续’　Café"), bold),
                List.of(), List.of(button), null, DialogModel.Kind.NOTICE, false, item, null, null, 1)).page();
        assertNotNull(page);
        assertEquals(312, page.width());
        measure(page.body(), page.width(), true);
        var action = page.actions().getFirst();
        assertSame(hint, action.tooltip());
        assertEquals("中〒中中 · é", visible(action.label()));
        assertTrue(action.label().children().contains(text(" · ",theme.colors().get("secondary"))));
        measure(action.label(), action.width(), false);
    }

    @Test void paperCallbacksKeepOriginalTicketAndRoles() {
        var model = new DialogModel(text("Pick"), List.of(), List.of(), List.of(
                new DialogModel.Button(text("Choice"),null,new ButtonRole.Pick(0))),
                new DialogModel.Button(text("Exit"),null,new ButtonRole.Cancel()),
                DialogModel.Kind.MULTI_ACTION, false);
        var provider = mock(DialogInstancesProvider.class);
        var base = mock(DialogBase.Builder.class, RETURNS_SELF);
        var button = mock(ActionButton.Builder.class, RETURNS_SELF);
        var type = mock(MultiActionType.Builder.class, RETURNS_SELF);
        when(provider.dialogBaseBuilder(any())).thenReturn(base);
        when(provider.plainMessageDialogBody(any(),anyInt())).thenReturn(mock(io.papermc.paper.registry.data.dialog.body.PlainMessageDialogBody.class));
        when(provider.actionButtonBuilder(any())).thenReturn(button);
        when(provider.multiAction(anyList())).thenReturn(type);
        var stop = new IllegalStateException("stop before registry");
        when(type.exitAction(any())).thenThrow(stop);
        var ticket = mock(DialogTicket.class);
        var player = mock(org.bukkit.entity.Player.class);
        try (var factory = mockStatic(DialogInstancesProvider.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            assertSame(stop,assertThrows(IllegalStateException.class,
                    () -> new PanelPresenter(theme).tryShow(player, model, ticket)));
        }
        verify(base).canCloseWithEscape(false);
        verify(base).afterAction(DialogBase.DialogAfterAction.CLOSE);
        var captor = org.mockito.ArgumentCaptor.forClass(DialogActionCallback.class);
        verify(provider,times(2)).register(captor.capture(), any());
        var response = mock(io.papermc.paper.dialog.DialogResponseView.class);
        captor.getAllValues().forEach(c -> c.accept(response, player));
        var calls = inOrder(ticket);
        calls.verify(ticket).accept(model.buttons().getFirst().role(),response,player);
        calls.verify(ticket).accept(model.exit().role(),response,player);
    }
}
