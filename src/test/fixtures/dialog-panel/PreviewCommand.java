package demo.harbor.external;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.text.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@CmdExecutor(alias = "harborx", description = "Preview harbor dialogs from the console")
public class PreviewCommand extends BaseCommandExecutor {
    private final UiService ui;
    public PreviewCommand(UiService ui) { this.ui = ui; }

    @CmdMapping(format = "<window> <viewer>")
    public void show(@CmdSender CommandSender sender, @CmdParam("window") String window,
                     @CmdParam("viewer") String name) {
        if (!(sender instanceof ConsoleCommandSender)) return;
        Player player = Bukkit.getPlayerExact(name);
        if (player == null) { sender.sendMessage("Offline: " + name); return; }
        if (!window.matches("(route|menu|friends|grid9|grid7|confirm|notice|long|scroll|unknown|form|booking|pages|label)-(zh|en)")) {
            sender.sendMessage("Use route/menu/friends/grid9/grid7/confirm/notice/long/scroll/unknown/form/booking/pages/label with -zh or -en");
            return;
        }
        var screens = new Screens(window.endsWith("-zh"));
        String key = ui.owner() + " " + window + " " + player.getName();
        if (window.startsWith("pages-")) {
            var pages = screens.pages(sender, key).show(ui, player);
            sender.sendMessage("OPEN " + key + " shown=" + pages.wasShown());
            pages.result().whenComplete((result, error) -> sender.sendMessage("RESULT " + key + " "
                    + (error == null ? result : error.getClass().getSimpleName())));
            return;
        }
        var screen = screens.build(window.split("-")[0], player.getUniqueId());
        var session = ui.show(player, screen);
        sender.sendMessage("OPEN " + key + " shown=" + session.wasShown());
        session.result().whenComplete((result, error) -> {
            String answer;
            if (error != null) {
                answer = error.getClass().getSimpleName();
            } else if (result.isCompleted() && result.value() instanceof FormResponse response) {
                answer = formAnswer((Form) screen, response);
            } else {
                answer = String.valueOf(result);
            }
            sender.sendMessage("RESULT " + key + " " + answer);
        });
    }

    private static String formAnswer(Form form, FormResponse response) {
        var inputs = form.inputs();
        String boat = response.get((TextInput) inputs.getFirst());
        String answer = switch (boat) {
            case "Oak", "Pine" -> "submitted " + boat;
            default -> "submitted other";
        };
        if (inputs.size() == 4) {
            answer += " " + response.get(inputs.get(1)) + " " + response.get(inputs.get(2))
                    + " " + response.get(inputs.get(3));
        }
        return answer;
    }
}

record Screens(boolean zh) {
    private Text t(String cn, String en) { return Text.plain(zh ? cn : en); }
    private Choice.Builder<String> choice(String cn, String en, int columns) {
        return Choice.<String>builder(t(cn,en)).columns(columns).cancel(t("返回","Back"));
    }
    UiIntent<?> build(String kind, UUID viewer) {
        return switch (kind) {
            case "route" -> choice("星湾港口","Star Bay Harbor",2)
                    .option("Go",t("出发","Go")).option("Stay",t("留下","Stay")).build();
            case "menu" -> menu();
            case "friends" -> friends(viewer);
            case "grid7", "grid9" -> grid(kind.equals("grid7") ? 7 : 9);
            case "scroll" -> scroll();
            case "confirm" -> Confirm.builder(t("拆除灯塔传送点？","Remove the lighthouse warp?"))
                    .icon(UiIcon.item(Material.LAVA_BUCKET)).status(t("不可撤销","Permanent change"))
                    .summary(t("北岸灯塔 · 公共传送点","North Light · Public warp"))
                    .addBody(t("移除后，所有旅客都将失去通往灯塔的快捷路线。","Everyone will lose the shortcut to the lighthouse."))
                    .yesTone(Tone.DANGER).yes(t("确认拆除","Remove warp")).no(t("保留","Keep warp")).build();
            case "notice" -> Notice.builder(t("潮汐夜航指南","Night ferry guide"))
                    .icon(UiIcon.item(Material.LANTERN)).status(t("今晚开放","Open tonight"))
                    .summary(t("星湾码头 · 三号泊位","Star Bay · Pier 3"))
                    .addBody(t("晚霞消退后，请沿着蓝色灯笼走到三号泊位，带上船票和一组火把。渡船会在月亮升起时离港，途中经过珊瑚礁和沉船遗址。想看海豚的旅客可以在船头等候，甲板两侧请留出通道。如果你在小岛上迷路了，沿石阶向上走就能找到灯塔。返程的船会在日出前靠岸，最后一班船离开前，守塔人会敲响三次铜钟，请大家及时回到码头。",
                            "Follow the blue lanterns to Pier 3 at dusk. Bring a ticket and a torch. Watch for dolphins near the reef and return when the keeper rings the bell three times."))
                    .button(t("收好船票","Got it")).build();
            case "long", "label" -> (kind.equals("label") ? choice("改签","Change ticket",1) : choice("星湾港务局特别公告：关于北岸灯塔至珊瑚群岛航线冬季停航期间的船票改签安排",
                    "Star Bay port authority winter timetable and ticket changes for the North Light ferry to Coral Island",1))
                    .option(ChoiceOption.builder("change",t("将我和所有同行旅客的往返船票改签到明天清晨从旧城区石桥码头出发的第一班渡船",
                            "Move every passenger on this booking to the first ferry from Old Bridge Pier tomorrow morning"))
                            .tone(Tone.PRIMARY).detail(t("免手续费","Free")).tooltip(t("保留原座位","Keep current seats")).build())
                    .option("later",t("稍后决定","Decide later")).build();
            case "unknown" -> choice("夜航通行证","Night pass",1).icon(UiIcon.item(Material.NETHER_STAR))
                    .addBody(t("船票标记 ★ 请出示给检票员。","Show the ticket marked ★ at the gate."))
                    .option(ChoiceOption.builder("pass",t("出示船票","Show ticket")).tone(Tone.SUCCESS).build()).build();
            case "booking" -> Form.builder(t("渡船预订","Ferry booking"))
                    .input(TextInput.builder("boat", t("船名","Boat name")).maxLength(24).build())
                    .input(ToggleInput.of("return", t("往返","Round trip"), false))
                    .input(ChoiceInput.of("deck", t("甲板","Deck"), List.of(
                            ChoiceOption.of("lower", t("下层","Lower")), ChoiceOption.of("upper", t("上层","Upper")))))
                    .input(SliderInput.builder("seats", t("座位","Seats"), 1, 4).step(1).initial(1).build())
                    .submit(t("预订","Book")).build();
            case "form" -> Form.builder(t("给船只命名","Name your boat"))
                    .addBody(t("最多输入二十四个字符。","Use up to 24 characters."))
                    .input(TextInput.builder("boat", t("船名","Boat name")).initial(zh ? "白帆号" : "White Sail").maxLength(24).build())
                    .submit(t("保存","Save")).build();
            default -> throw new IllegalArgumentException(kind);
        };
    }

    UiPage<Integer, String> pages(CommandSender sender, String key) {
        return UiPage.of(1).<String>view(step -> {
            sender.sendMessage("VIEW " + key + " " + step);
            var label = switch (step) {
                case 1 -> t("下一步", "Next");
                case 2 -> t("预订", "Book");
                default -> t("完成", "Finish");
            };
            return choice("行程 " + step, "Journey " + step, 1).option("step" + step, label).build();
        }).onAsync((step, value) -> {
            sender.sendMessage("ACTION " + key + " " + value);
            if (step == 2) return CompletableFuture.supplyAsync(() -> UiPage.next(3),
                    CompletableFuture.delayedExecutor(3, TimeUnit.SECONDS));
            return CompletableFuture.completedFuture(step == 1 ? UiPage.next(2) : UiPage.end());
        });
    }

    private Choice<String> menu() {
        var c = choice("星湾港口","Star Bay Harbor",1).icon(UiIcon.item(Material.LANTERN))
                .summary(t("选择一项服务，开始今天的旅程。","Choose a service to start your trip."))
                .status(t("晴朗 · 余额 1,280 枚金币","Clear skies · 1,280 coins"));
        String[] cn = {"查看海图","搭乘渡船","领取补给","修理装备","放弃委托","阅读港报"};
        String[] en = {"Sea chart","Board ferry","Claim supplies","Repair gear","Abandon job","Harbor news"};
        String[] details = {"全岛","18 金币","可领取","耐久 23%","不可撤销","3 条新消息"};
        String[] notes = {"All islands","18 coins","Ready","23% left","Permanent","3 unread"};
        Material[] icons = {Material.MAP,Material.ENDER_PEARL,Material.BREAD,Material.DIAMOND_PICKAXE,Material.LAVA_BUCKET,Material.BOOK};
        Tone[] tones = {Tone.DEFAULT,Tone.PRIMARY,Tone.SUCCESS,Tone.WARNING,Tone.DANGER,Tone.INFO};
        for (int i=0;i<6;i++) c.option(ChoiceOption.builder("service"+(i+1),t(cn[i],en[i]))
                .icon(UiIcon.item(icons[i])).tone(tones[i]).detail(t(details[i],notes[i])).build());
        return c.build();
    }

    private Choice<String> friends(UUID viewer) {
        var c = choice("我的好友","My friends",2).status(t("在线 6 / 10","6 / 10 online"))
                .summary(t("选择好友查看行程。","Choose a friend to see their route."));
        String[] cn = {"白帆","北辰","小满","长夏","山雀","青竹","木棉","星河","海盐","松风"};
        String[] en = {"Sail","Polaris","June","Sunny","Robin","Bamboo","Kapok","Nova","Salty","Pine"};
        for (int i=0;i<10;i++) {
            UUID id = i==0 ? viewer : UUID.nameUUIDFromBytes(("OfflinePlayer:"+en[i]).getBytes(StandardCharsets.UTF_8));
            c.option(ChoiceOption.builder(en[i], t(cn[i],en[i])).icon(UiIcon.head(id))
                    .tone(i<6 ? Tone.SUCCESS : Tone.DEFAULT).detail(i<6 ? t("在线","Online") : t("离线","Away")).build());
        }
        return c.build();
    }

    private Choice<String> grid(int count) {
        var c = choice("码头集市","Pier market",3).summary(t("今日在售 "+count+" 件商品",count+" offers today"));
        String[] cn = {"苹果","面包","蜂蜜","皮革","铁锭","金锭","紫晶","绿宝石","钻石"};
        String[] en = {"Apple","Bread","Honey","Hide","Iron","Gold","Amethyst","Emerald","Diamond"};
        Material[] items = {Material.APPLE,Material.BREAD,Material.HONEY_BOTTLE,Material.LEATHER,Material.IRON_INGOT,
                Material.GOLD_INGOT,Material.AMETHYST_SHARD,Material.EMERALD,Material.DIAMOND};
        for (int i=0;i<count;i++) c.option(ChoiceOption.builder(en[i],t(cn[i],en[i]))
                .icon(UiIcon.item(items[i])).tone(i<3 ? Tone.DEFAULT : i<6 ? Tone.INFO : Tone.PRIMARY).build());
        return c.build();
    }

    private Choice<String> scroll() {
        var c = choice("沿岸航线","Coastal routes",1).status(t("共 20 站","20 stops"));
        String[] cn = {"南门","钟楼","石桥","旧港","鱼市","盐田","沙洲","风车","松林","灯塔",
                "海崖","铜矿","月湾","花园","浅滩","船厂","珊瑚岛","鲸骨湾","北岸","归帆港"};
        String[] en = {"South Gate","Belfry","Stone Bridge","Old Port","Fish Market","Salt Flats","Sandbar","Windmill","Pine Woods","Lighthouse",
                "Sea Cliffs","Copper Mine","Moon Bay","Gardens","Shoals","Shipyard","Coral Isle","Whale Bay","North Shore","Sailhaven"};
        for (int i=0;i<20;i++) c.option(ChoiceOption.builder("stop"+(i+1),t((i+1)+". "+cn[i],(i+1)+". "+en[i]))
                .detail(t((2*i+3)+" 分钟",(2*i+3)+" min")).build());
        return c.build();
    }
}
