package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.dialog.layout.*;
import com.ultikits.ultitools.ui.layout.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SmoothSkinTest {
    private static final Text TITLE = Text.plain("Gift");
    private static final Component LABEL = Component.text("Gift");

    private static int bytes(Component c) {
        return GsonComponentSerializer.gson().serialize(c).getBytes(StandardCharsets.UTF_8).length;
    }

    private static DialogModel page(int count, TextMeasure measure, boolean custom) {
        var builder = Form.builder(TITLE);
        for (int i=0; i<count; i++) builder.input(ToggleInput.of("gift"+i,TITLE,i%2==0));
        var form = builder.build();
        var view = FormPage.of(form,ignored -> 1);
        if (custom) view.style(LayoutPart.PLATE,(s,ignored) -> s.topLeftRadius(3).bottomRightRadius(5).shadow(true));
        var layout = view.build();
        var scope = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,measure,ignored -> LABEL);
        var drawing = Drawing.layout(layout,scope.locale(),measure,scope.resolve());
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE);
        var page = renderer.compile(layout,drawing,LayoutHits.of(drawing,Math.ceilDiv(drawing.height(),9),null),
                scope,LABEL,ignored -> {});
        var leave = new DialogModel.Button(LABEL,null,new ButtonRole.Cancel());
        var submit = new DialogModel.Button(LABEL,null,new ButtonRole.Submit());
        var plain = new DialogModel(LABEL,List.of(),DialogMapper.inputs(form,null,scope.resolve()),
                List.of(submit),leave,DialogModel.Kind.MULTI_ACTION,true);
        return FormPageInputs.packed(plain,page,leave,layout.controlTheme(),(FormPage<Integer>)layout.root(),
                scope,renderer,new ArrayList<>());
    }

    @Test void bothStatesKeepTheirNativeValuesAndFitSeventeenRows() {
        for (boolean custom : List.of(false,true)) for (int count : List.of(1,17)) {
            var before = page(count,LayoutFonts.INSTANCE,custom);
            var after = page(count,LayoutFonts.CURVES,custom);
            assertEquals(before.inputs(),after.inputs());
            assertEquals(count,after.inputs().size());
            for (var input : after.inputs()) {
                var options = ((DialogModel.Single)input).options();
                assertEquals(List.of("false","true"),options.stream().map(DialogModel.Option::id).toList());
                assertNotEquals(options.getFirst().display(),options.getLast().display());
            }
            System.out.println("SKIN "+count+" custom="+custom+" "+size(before)+" -> "+size(after));
            assertTrue(size(after)<=size(before));
            assertTrue(size(after)<=LayoutRenderer.FormSize.LIMIT);
        }
    }

    private static int size(DialogModel model) {
        int size = bytes(model.title())+bytes(model.exit().label())+bytes(model.body().getFirst());
        for (var button : model.buttons()) size += bytes(button.label());
        for (var input : model.inputs()) {
            size += bytes(input.label());
            for (var option : ((DialogModel.Single)input).options()) size += bytes(option.display());
        }
        return size;
    }

    @Test void onlyCurvePagesRequestAnalyticCornersForCustomPlates() {
        assertFalse(GsonComponentSerializer.gson().serialize(page(1,LayoutFonts.INSTANCE,true).body().getFirst()).contains("/rim"));
        assertTrue(GsonComponentSerializer.gson().serialize(page(1,LayoutFonts.CURVES,true).body().getFirst()).contains("/rim"));
    }
}
