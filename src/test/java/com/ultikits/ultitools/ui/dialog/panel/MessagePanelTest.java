package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.compat.NeedsSprites;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.layout.*;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.body.PlainMessageDialogBody;
import io.papermc.paper.registry.data.dialog.type.MultiActionType;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class MessagePanelTest {
    @TempDir java.nio.file.Path directory;

    private final DialogModel.Button no = new DialogModel.Button(Component.text("Back"),null,new ButtonRole.No());
    private final DialogModel.Button yes = new DialogModel.Button(Component.text("Erase"),null,
            new ButtonRole.Yes(),Tone.DANGER,null,null);
    private final DialogModel.Button exit = new DialogModel.Button(Component.text("Leave"),null,new ButtonRole.Cancel());
    private final DialogModel.Button ok = new DialogModel.Button(Component.text("OK"),null,new ButtonRole.Ack());

    private static String json(Component text) {
        WindowFonts.check(text);
        return GsonComponentSerializer.gson().serialize(text).toLowerCase(Locale.ROOT);
    }

    private static PanelLayout.Page sent(DialogModel model) {
        try (var adapters = mockConstruction(PaperDialogPresenter.class)) {
            var presenter = new PanelPresenter(PanelTheme.read(Map.of(),ignored -> {}));
            var player = mock(Player.class);
            var ticket = mock(DialogTicket.class);
            assertThat(presenter.tryShow(player,model,ticket)).isNull();
            var sent = ArgumentCaptor.forClass(PanelLayout.Page.class);
            verify(adapters.constructed().getFirst()).showPanel(same(player),sent.capture(),same(ticket));
            return sent.getValue();
        }
    }

    @Test void previousAndNextMatchAnOrdinaryAnswerWithEitherPackSetup() {
        for (boolean smooth : List.of(false,true)) {
            for (boolean confirm : List.of(false,true)) {
                var labels = navigation(confirm,smooth,null,Map.of());
                assertThat(labels.get(labels.size()-2)).isEqualTo(labels.getFirst());
                assertThat(json(labels.getLast())).contains("#262c38","#5c708c","1/2");
            }
        }
    }

    @Test void serverPaletteAppliesWithoutSendingInternalButtonsToPartCallbacks() {
        var calls = new ArrayList<Integer>();
        var theme = Theme.serverOr(Theme.LIGHT.toBuilder().render(ButtonPart.LABEL,ctx -> {
            calls.add(ctx.state().index());
            return ctx.content();
        }).build());
        var labels = navigation(true,true,theme,Map.of("button","#402060"));
        assertThat(calls).containsExactly(0,1);
        assertThat(labels.get(2)).isEqualTo(labels.getFirst());
        assertThat(json(labels.getLast())).contains("#402060");
    }

    @Test void onlyTheUnrenderableTurnFallsBackToPlainText() {
        var next = Component.text("1/2 >");
        try (var text = mockStatic(Text.class,CALLS_REAL_METHODS)) {
            text.when(() -> Text.literal(next)).thenThrow(new IllegalArgumentException("unsupported label"));
            var labels = navigation(false,false,null,Map.of());
            assertThat(labels.getLast()).isEqualTo(next);
            assertThat(json(labels.getFirst())).contains("#262c38");
            assertThat(labels.get(1)).isEqualTo(labels.getFirst());
        }
    }

    private List<Component> navigation(boolean confirm, boolean smooth, Theme theme, Map<String,String> colors) {
        var answer = new DialogModel.Button(Component.text("< 1/2"),null,confirm ? no.role() : ok.role());
        var actions = confirm ? List.of(answer,yes) : List.of(answer);
        var model = new DialogModel(Component.text("Town"),List.of(Component.text("row\n".repeat(8)+"end")),
                List.of(),actions,null,confirm ? DialogModel.Kind.CONFIRMATION : DialogModel.Kind.NOTICE,
                false,null,null,null,actions.size(),theme);
        var provider = mock(DialogInstancesProvider.class);
        when(provider.dialogBaseBuilder(any())).thenReturn(mock(DialogBase.Builder.class,RETURNS_SELF));
        when(provider.plainMessageDialogBody(any(),anyInt())).thenReturn(mock(PlainMessageDialogBody.class));
        when(provider.actionButtonBuilder(any())).thenReturn(mock(ActionButton.Builder.class,RETURNS_SELF));
        when(provider.multiAction(anyList())).thenReturn(mock(MultiActionType.Builder.class,RETURNS_SELF));
        try (var factory = mockStatic(DialogInstancesProvider.class); var dialogs = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> Dialog.create(any())).thenReturn(mock(Dialog.class));
            var presenter = new PanelPresenter(PanelTheme.read(colors,ignored -> {}));
            var viewer = BuildScope.of(Theme.DARK,288,Locale.ROOT,smooth ? LayoutFonts.CURVES : LayoutFonts.INSTANCE,
                    text -> ((Text.Literal)text).component());
            assertThat(presenter.tryShow(mock(Player.class),model,mock(DialogTicket.class),viewer)).isNull();
            var labels = ArgumentCaptor.forClass(Component.class);
            verify(provider,times(actions.size()+2)).actionButtonBuilder(labels.capture());
            return labels.getAllValues();
        }
    }

    @NeedsSprites
    @Test void bothRoutesKeepModelOrderAndUseThePagePlateAndFonts() {
        for (boolean page : List.of(false,true)) {
            for (boolean confirm : List.of(false,true)) {
                var buttons = confirm ? List.of(no,yes) : List.of(ok);
                var kind = confirm ? DialogModel.Kind.CONFIRMATION : DialogModel.Kind.NOTICE;
                var model = new DialogModel(Component.text("Town"),List.of(Component.text("Line one\nLine two")),
                        List.of(),buttons,page ? exit : null,page ? DialogModel.Kind.MULTI_ACTION : kind,page,
                        UiIcon.head(new UUID(1,2)),Component.text("Summary"),Component.text("Status"),buttons.size(),null);
                var shown = sent(model);
                assertThat(shown.width()).isEqualTo(300);
                assertThat(json(shown.body())).contains("town","summary","status","line one","line two","player",
                        "#10141c",confirm ? "#ff7078" : "#ffd666","ultitools.l"+PanelPack.VERSION+".");
                assertThat(shown.actions()).extracting(PanelLayout.Action::role)
                        .containsExactlyElementsOf(buttons.stream().map(DialogModel.Button::role).toList());
                if (confirm) assertThat(json(shown.actions().getLast().label())).contains("#eb4858","erase");
                assertThat(shown.escapeCloses()).isEqualTo(page);
                assertThat(shown.notice()).isEqualTo(!page && !confirm);
                if (page) assertThat(shown.exit().role()).isEqualTo(exit.role());
                else assertThat(shown.exit()).isNull();
            }
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "288, false, Delete all archived drafts and remove the saved copy for JJ?",
            "289, false, Delete all archived drafts and remove the saved copy for Jo?",
            "276, true, 是否永久删除港湾镇所有居民的草稿并清空备份（共计3份）？",
            "277, true, Delete all saved drafts for the Harbor planning team now?",
            "289, false, 是否永久删除港湾镇所有居民的草稿并清空所有备份（共4 个）？"
    })
    void onlyOversizedMessageHeadingsUseTheFullNativeTitle(int width, boolean icon, String title,
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        assertThat(LayoutFonts.INSTANCE.width(title,FontSize.TITLE,true)).isEqualTo(width);
        var panel = new PanelLayout(PanelTheme.read(Map.of(),ignored -> {}));
        var warnings = new ArrayList<String>();
        try (var panels = new PanelDelivery(dir,"7.16.0",warnings::add,mock(DialogPresenter.class),PanelPresenter::new,() -> {})) {
            for (boolean confirm : List.of(false,true)) {
                var buttons = confirm ? List.of(no,yes) : List.of(ok);
                var kind = confirm ? DialogModel.Kind.CONFIRMATION : DialogModel.Kind.NOTICE;
                var model = new DialogModel(Component.text(title),List.of(Component.text("Read")),List.of(),buttons,null,
                        kind,false,icon ? UiIcon.head(new UUID(1,2)) : null,null,null,buttons.size(),null);
                var page = PanelDelivery.renderFor(panels,"Shop",() -> panel.messages(model,null).getFirst().page());
                assertThat(json(page.body())).contains("read","#10141c");
                if (width > (icon ? 276 : 288)) {
                    assertThat(page.title()).isEqualTo(model.title().shadowColor(net.kyori.adventure.text.format.ShadowColor.none()));
                    assertThat(warnings).containsExactly("Unsupported panel layout for Shop (unsupported TITLE). "
                            + "Using the default for this part. Use plain text within the slot or remove its custom style or renderer.");
                } else {
                    assertThat(page.title()).isEqualTo(Component.empty());
                    assertThat(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                            .serialize(page.body())).contains(title);
                    assertThat(warnings).isEmpty();
                }
            }
        }
    }

    @Test void aReplacementHeadingAndALiteralEllipsisStayOnThePanel() {
        var theme = Theme.DARK.toBuilder().render(LayoutPart.TITLE,ctx -> Node.text(Text.plain("Read…"))).build();
        var model = new DialogModel(Component.text("Panel limit ".repeat(10)),List.of(Component.text("Line")),
                List.of(),List.of(ok),null,DialogModel.Kind.NOTICE,false,null,null,null,1,theme);
        var page = sent(model);
        assertThat(page.title()).isEqualTo(Component.empty());
        assertThat(json(page.body())).contains("read…");
    }

    @Test void anUnavailableTitleSpriteDoesNotDiscardThePlateOrActions() {
        var theme = Theme.LIGHT.toBuilder().render(LayoutPart.TITLE,
                ctx -> TestNodes.sprite("motion/missing",8,8,0xffffff)).build();
        var model = new DialogModel(Component.text("Town"),List.of(Component.text("Read")),
                List.of(),List.of(no,yes),exit,DialogModel.Kind.MULTI_ACTION,true,null,null,null,2,theme);
        var page = sent(model);
        assertThat(json(page.title())).contains("town");
        assertThat(json(page.body())).contains("read","#eaf1f7");
        assertThat(json(page.actions().getLast().label())).contains("erase","#b33142");
    }

    @Test void aBrokenLabelAndDynamicLineLeaveOtherPartsIntact() {
        var theme = Theme.LIGHT.toBuilder().render(ButtonPart.LABEL,c -> {
            if (c.state().index()==0) throw new IllegalArgumentException("broken");
            return c.content();
        }).build();
        var model = new DialogModel(Component.text("Town"),List.of(Component.translatable("key.jump"),
                Component.text("Readable")),List.of(),List.of(no,yes),exit,DialogModel.Kind.MULTI_ACTION,true,
                null,null,null,2,theme);
        var page = sent(model);
        assertThat(json(page.body())).contains("key.jump","readable","town","#eaf1f7");
        assertThat(json(page.actions().getFirst().label())).contains("back");
        assertThat(json(page.actions().getLast().label())).contains("erase","#b33142");
    }

    @Test void decoratedAndMixedParagraphsUseTheActualNumberOfLines() {
        var text = Component.text("Read this paragraph. ".repeat(36));
        for (Component content : List.<Component>of(text.decorate(TextDecoration.ITALIC),text.decorate(TextDecoration.UNDERLINED),
                text.append(Component.text("last").decorate(TextDecoration.STRIKETHROUGH)),
                Component.text("❤️").append(text),text.hoverEvent(Component.text("More")),
                Component.text("عربي ".repeat(130)),Component.translatable("key.jump").append(text))) {
            checkPages(content);
        }
        var numbered = Component.text("line\n".repeat(20)+"end").decorate(TextDecoration.ITALIC);
        assertThat(checkPages(numbered)).hasSize(3);
    }

    @Test void aHoverOverManyColorsIsSentOncePerLineAndKeepsEveryGlyph() {
        var gradient = Component.text().hoverEvent(HoverEvent.showText(Component.text("h".repeat(22_000))))
                .clickEvent(ClickEvent.copyToClipboard("c".repeat(22_000))).insertion("i".repeat(22_000));
        for (int i=0; i<370; i++) gradient.append(Component.text("a",TextColor.color(0x102030+i)));
        var page = sent(confirmation(Component.textOfChildren(gradient,Component.text("plain",TextColor.color(0x445566))
                .hoverEvent(HoverEvent.showText(Component.text("other"))))));
        String body = GsonComponentSerializer.gson().serialize(page.body());
        // Each of the eight lines holds 48 of these letters.
        for (char c : "hci".toCharArray())
            assertThat(body.split(String.valueOf(c).repeat(22_000),-1).length-1).as("copies of "+c).isEqualTo(8);
        var styles = new ArrayList<Style>();
        collectLetters(page.body(),Style.empty(),styles);
        assertThat(styles).hasSize(370+5);
        for (int i=0; i<370; i++) {
            var style = styles.get(i);
            assertThat(style.color()).isEqualTo(TextColor.color(0x102030+i));
            assertThat(style.hoverEvent()).isEqualTo(gradient.build().hoverEvent());
            assertThat(style.clickEvent()).isEqualTo(gradient.build().clickEvent());
            assertThat(style.insertion()).isEqualTo(gradient.build().insertion());
        }
        assertThat(styles.getLast().hoverEvent()).isEqualTo(HoverEvent.showText(Component.text("other")));
    }

    @Test void eventsNeverSpreadToNeighbouringText() {
        var hover = HoverEvent.showText(Component.text("tip"));
        var page = sent(confirmation(Component.text("aa").append(Component.text("bb").hoverEvent(hover)
                .append(Component.text("c",TextColor.color(0x123456)))).append(Component.text("dd"))));
        var styles = new ArrayList<Style>();
        collectLetters(page.body(),Style.empty(),styles);
        assertThat(styles).extracting(Style::hoverEvent).containsExactly(null,null,hover,hover,hover,null,null);
    }

    @Test void nativeLinesThatStayTooLargeUseThePlainDialog() {
        // Each letter ends the previous hover region, so no single line can share the large one.
        var line = Component.text().hoverEvent(HoverEvent.showText(Component.text("h".repeat(60_000))));
        for (int i=0; i<100; i++) line.append(Component.text("a"))
                .append(Component.text("b").hoverEvent(HoverEvent.showText(Component.text("small"))));
        assertOversized(line.build());
    }

    @Test void threeOversizedMessagesKeepThePanelForOrdinaryOnes() {
        assertOversized(oversizedLines());
    }

    @Test void anOversizedLaterPageUsesThePlainDialogFromTheStart() {
        assertOversized(Component.text("1\n2\n3\n4\n5\n6\n7\n8\n").append(oversizedLines()));
    }

    @Test void largeTextSpreadOverTwoPagesKeepsThePanel() {
        var part = Component.text("h".repeat(47_000));
        var lines = Component.text("one\ntwo\nthree\nfour\nfive")
                .hoverEvent(HoverEvent.showText(Component.textOfChildren(part,part,part)));
        var pages = checkPages(Component.textOfChildren(lines,Component.text("\nsix\nseven\neight\n"),lines));
        assertThat(pages).hasSize(2);
        var sizes = pages.stream().mapToInt(page -> json(page.page().body()).length()).toArray();
        assertThat(sizes[0]).isBetween(700_000,1024*1024);
        assertThat(sizes[1]).isBetween(700_000,1024*1024);
    }

    // Eight lines each need their own copy of a 141,000-byte hover.
    private static Component oversizedLines() {
        var part = Component.text("h".repeat(47_000));
        return Component.text("one\ntwo\nthree\nfour\nfive\nsix\nseven\neight")
                .hoverEvent(HoverEvent.showText(Component.textOfChildren(part,part,part)));
    }

    private void assertOversized(Component body) {
        var warnings = new ArrayList<String>();
        var plain = mock(DialogPresenter.class);
        var big = confirmation(body);
        var small = confirmation(Component.text("hello"));
        try (var adapters = mockConstruction(PaperDialogPresenter.class); var clients = mockStatic(PanelClient.class);
             var panels = new PanelDelivery(directory,"7.17.0",warnings::add,plain,PanelPresenter::new,() -> {})) {
            clients.when(() -> PanelClient.supported(any())).thenReturn(true);
            var config = new YamlConfiguration();
            config.set("dialog-panel.mode","merged");
            panels.reload(config);
            warnings.clear();
            for (int i=0; i<3; i++) {
                var player = mock(Player.class);
                var ticket = mock(DialogTicket.class);
                PanelDelivery.renderFor(panels,"Shop",() -> {
                    panels.show(player,big,ticket);
                    return null;
                });
                // The plain presenter receives the complete message and the live answer buttons.
                verify(plain).show(player,big,ticket);
            }
            assertThat(warnings).filteredOn(w -> !w.contains("body text")).singleElement().asString()
                    .contains("Shop","message text over 1 MiB","original plain dialog");
            var player = mock(Player.class);
            var ticket = mock(DialogTicket.class);
            panels.show(player,small,ticket);
            verify(plain,never()).show(player,small,ticket);
            var presenter = adapters.constructed().stream()
                    .filter(each -> !mockingDetails(each).getInvocations().isEmpty()).toList();
            assertThat(presenter).hasSize(1);
            verify(presenter.getFirst()).showPanel(same(player),any(PanelLayout.Page.class),same(ticket));
            verifyNoMoreInteractions(presenter.getFirst());
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    private DialogModel confirmation(Component body) {
        return new DialogModel(Component.text("Town"),List.of(body),List.of(),List.of(no,yes),null,
                DialogModel.Kind.CONFIRMATION,false);
    }

    /** The effective style of every visible letter, skipping the plate's translated glyphs and the heading. */
    private static void collectLetters(Component part, Style parent, List<Style> out) {
        var style = part.style().merge(parent,Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (part instanceof TextComponent text && style.font()==null)
            text.content().chars().filter(Character::isLetter).forEach(ignored -> out.add(style));
        for (var child : part.children()) collectLetters(child,style,out);
    }

    private List<PanelLayout.MessagePage> checkPages(Component body) {
        var model = new DialogModel(Component.text("Town"),List.of(body),List.of(),List.of(no,yes),
                exit,DialogModel.Kind.MULTI_ACTION,true);
        var pages = new PanelLayout(PanelTheme.read(Map.of(),ignored -> {})).messages(model,null);
        assertThat(pages.size()).isGreaterThan(1);
        for (var message : pages) {
            var page = message.page();
            assertThat(page.actions()).extracting(PanelLayout.Action::role).containsExactly(no.role(),yes.role());
            assertThat(page.exit().role()).isEqualTo(exit.role());
            var parts = page.body().children();
            assertThat(parts).hasSize(19); // Ten plate rows, nine separators.
            for (int i=0; i<parts.size(); i+=2) {
                var row = parts.get(i);
                assertThat(json(row)).doesNotContain("\\n");
                if (json(row).contains("italic")) assertThat(PanelText.read(row,PanelText.defaults()).width()).isLessThanOrEqualTo(288);
            }
        }
        return pages;
    }

    @Test void variationSelectorsKeepTheStyledHeadingStatusSummaryAndButton() {
        var label = Component.text("Love ❤️");
        var button = new DialogModel.Button(label,null,new ButtonRole.Ack(),Tone.PRIMARY,null,label);
        var model = new DialogModel(label,List.of(label),List.of(),List.of(button),null,DialogModel.Kind.NOTICE,
                false,null,label,label,1,null);
        var page = sent(model);
        assertThat(page.title()).isEqualTo(Component.empty());
        assertThat(json(page.body())).contains("love","#ffd666","#a8b4c6");
        assertThat(json(page.actions().getFirst().label())).contains("love","#4a86ff");
    }

    @Test void deferredRenderingKeepsTheOwnerForDiagnostics(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var warnings = new ArrayList<String>();
        var theme = Theme.DARK.toBuilder().render(LayoutPart.TITLE,
                ctx -> TestNodes.sprite("motion/missing",8,8,0xffffff)).build();
        var model = new DialogModel(Component.text("Town"),List.of(Component.text("read\n".repeat(11))),
                List.of(),List.of(ok),null,DialogModel.Kind.NOTICE,false,null,null,null,1,theme);
        try (var panels = new PanelDelivery(dir,"7.16.0",warnings::add,mock(DialogPresenter.class),PanelPresenter::new,() -> {})) {
            var panel = new PanelLayout(PanelTheme.read(Map.of(),ignored -> {}));
            var pages = PanelDelivery.renderFor(panels,"Shop",() -> panel.messages(model,null));
            pages.getLast();
            assertThat(warnings).singleElement().asString().contains("Shop","TITLE");
        }
    }

    @Test void overOneCompactWindowBudgetStillReachesTheLastLine() {
        var model = new DialogModel(Component.text("Chapter"),List.of(Component.text("a".repeat(8200)+"\nend")),
                List.of(),List.of(ok),null,DialogModel.Kind.NOTICE,false);
        var panel = new PanelLayout(PanelTheme.read(Map.of(),ignored -> {}));
        var pages = panel.messages(model,null);
        assertThat(pages.size()).isGreaterThan(2);
        assertThat(json(pages.getFirst().page().body())).doesNotContain("end");
        assertThat(json(pages.getLast().page().body())).contains("end");
    }

    @Test void longTextWrapsAcrossPagesWithoutMovingAnswersOrDroppingRows() {
        var panel = new PanelLayout(PanelTheme.read(Map.of(),ignored -> {}));
        for (var actions : List.of(List.of(no,yes),List.of(ok))) {
            var model = new DialogModel(Component.text("Town"),List.of(
                    Component.text("first\n"+"中文".repeat(210)+"\nlast")),List.of(),actions,exit,
                    DialogModel.Kind.MULTI_ACTION,true);
            var pages = panel.messages(model,null);
            assertThat(pages.size()).isGreaterThan(1);
            assertThat(json(pages.getFirst().page().body())).contains("first").doesNotContain("last");
            assertThat(json(pages.getLast().page().body())).contains("last").doesNotContain("first");
            int characters = 0;
            for (var message : pages) {
                var page = message.page();
                characters += (int) json(page.body()).chars().filter(c -> c=='中' || c=='文').count();
                assertThat(page.actions()).isEqualTo(pages.getFirst().page().actions());
                assertThat(page.exit().role()).isEqualTo(exit.role());
                assertThat(page.columns()).isEqualTo(actions.size()==1 ? 3 : 2);
                assertThat(page.body().children()).hasSameSizeAs(pages.getFirst().page().body().children());
            }
            assertThat(characters).isEqualTo(420);
        }
    }
}
