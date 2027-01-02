# Star Bay Harbor dialog delivery

Use a disposable Paper 26.3 build 258 server, JDK 25 and a matching vanilla client on the same loopback network. Use 1280×800, GUI scale 3, default font, English (US) unless specified. Start with no local packs, no server pack and the Nether enabled. Use a new game directory for each uncached client. Set Server Resource Packs to Prompt before each indicated connection. A player name change alone does not clear a cached ZIP.

## Setup

Run the commands from the fixture source directory (`fixture-src/` in the handover). Use absolute paths. Set `API` to the candidate JAR, `LIBS` to Paper's bundle libraries directory, `OUT` to a scratch directory and `PACK` to the matching panel ZIP. Set `CONTROL` to the released 7.14.1 JAR. Skip compilation when the fixture JARs are supplied.

```sh
bash "$PWD/build.sh" "$API" "$LIBS" "$OUT" "$CONTROL"
bash "$PWD/serve.sh" "$PACK"
```

Keep the second command in a separate terminal. It runs JDK `jwebserver` on 127.0.0.1:18715. Save its PID, printed paths, SHA-1s and GET log. Check that panel.zip and retry.zip match the supplied digest, wrong.zip differs, and missing.zip is absent. The generated other.zip changes a stick's icon to a diamond. The local merged.zip adds that marker to the supplied pack. Neither test ZIP replaces the candidate on disk.

With Paper stopped put the candidate and HarborExternal.jar in `plugins/` and HarborModule.jar in `plugins/UltiTools/plugins/`. Start Paper. Check `plugins` and `ul list` for HarborExternal and HarborModule. Replace the existing section of `plugins/UltiTools/config.yml` and run `ul reload` after every edit. On snapshots with `self-host: false`, auto mode with an empty URL logs `No GitHub panel pack on snapshot builds.`

```yaml
dialog-panel:
  mode: "auto"
  controls: "off"
  url: "http://127.0.0.1:18715/panel.zip"
  colors: {}
```

Use the console, substituting the exact player name for Alex. For each Go or Stay, open `harborm route-en Alex` first unless the choice is already open. The external equivalent is `harborx route-en Alex`. Both accept `-zh` and `-en` on route, menu, friends, grid7, grid9, scroll, long, label, unknown, form, booking, pages, notice and confirm. Use a fresh connection per section unless continuing an equipped session. Keep `plugins/UltiTools/dialog-used` after the first section. Restore the above block between source tests.

For every step keep screenshots, server and client logs and the corresponding interval of the mirror log. Match `JOIN <name> <uuid>`, `WORLD <name> timeout=...`, `PACK <name> <id> <status>` and exactly one `OPEN ...` and `RESULT ... Completed[value=Go]` or the specified answer per window. The fixture samples wasShown() immediately after queuing the window, so `shown=false` is normal. Verify display from the client recording and the matching RESULT callback regardless of this flag. Panel ID is `34a5b37c-78cd-4705-bb56-9050bda39764`. Use the camera and logs to verify that the client remains connected through each required answer. Check visible labels and decoration separately from status. For absence of an offer, observe through world entry and the answer, with no panel prompt, status or GET. Use a successful join as a logging control. An unobserved timing condition leaves the case unverified.

## Released control for all sections

Start a separate clean server with only the two JARs from `control/` under `plugins/`. Run `harborx form-en Alex`, type Oak and save. Run `harborx route-en Alex`, click Go, reconnect with Prompt enabled and repeat for Stay. Check for plain controls, `CONTROL Oak=true`, `CONTROL Completed[value=Go]` and `CONTROL Completed[value=Stay]`. There is no panel prompt, GET, status, dialog-used file or panel color diagnostic in 7.14.1. A server.properties pack can still load independently. Multi-step pages and themed layouts require the candidate. Stop this server and return to the candidate before proceeding.

## ultitools.ui.panel-delivery

1. On a fresh server confirm the marker is absent. Join, run `harborm form-en Alex`, replace the name with Oak and save. Expect `submitted Oak` and no marker. Rejoin and select Go. Expect plain English, no offer on either connection and an empty marker after Go. Check the console for one INFO message in the server language when the choice opens. It explains that future joins get the offer and online players need to reconnect. Check that it does not repeat after restart.
2. Restart Paper. Set the client language to Simplified Chinese (zh_cn). With an empty download cache join and leave the optional prompt open. In a second shell set `mirror` to the printed mirror PID. Run `kill -STOP "$mirror"`, accept, then move and select Stay before resuming. Keep the pause short. Capture movement and the plain window between ACCEPTED and DOWNLOADED.
3. Always run `kill -CONT "$mirror"` even if the step fails. Check GET /panel.zip 200 and SUCCESSFULLY_LOADED. Run `harborx route-zh Alex`, capture 星湾港口 on a panel and click 出发. Check the last three choice results in order, module Go, module Stay, external Go. Return to en_us.

## ultitools.ui.dialog-panel

Continue on the loaded client. Run the following sequence first in en_us, then in zh_cn, changing every command suffix from `-en` to `-zh`. Capture each screen before acting. Require a dark sheet with side borders, a readable title and the original yellow warning icon. Check for overlapping text, missing glyphs, stray keys, line breaks through a row and clipped controls. In each window, hover over each button, then move the pointer away and use Tab to focus each button. Skip the warning icon without activating it. Check all four sides for a continuous white outline one GUI pixel wide in both cases. Match each click to one `Completed[value=…]` in the log.

1. `harborx menu-en Alex` shows a lantern, status, summary and six icons with right-hand details. Compare the six left stripes in order (slate, blue, green, amber, red, cyan). Abandon job has a darker red background. Choose Board ferry / 搭乘渡船 for `service2`.
2. `harborm friends-en Alex` shows ten head icons in two columns. Choose Pine / 松风 for `Pine`. Default heads are valid offline.
3. `harborx grid9-en Alex` and `harborx grid7-en Alex` use three columns. Choose the last item on each, Diamond / 钻石 then Amethyst / 紫晶. Verify `Diamond`, `Amethyst` and that the short last row is visible and clickable.
4. `harborm scroll-en Alex` lists 20 stops. Scroll to 20 and choose Sailhaven / 归帆港 for `stop20`.
5. `harborm notice-en Alex` shows the wrapped ferry guide. Read to the end and acknowledge with Got it / 收好船票 for `ACK`.
6. `harborx confirm-en Alex` shows a red status, Keep warp before Remove warp and a separate exit. Press Esc and verify one `Closed[reason=PLAYER]` result. Reopen and click Leave for the same close result. Reopen and click Remove warp / 确认拆除 for `true`, then reopen and click Keep warp / 保留 for `false`. Restore en_us.

## ultitools.ui.dialog-panel.neg-width

With the same pack and English client, open `harborx label-en Alex`. Hover the first button. The label ends in an ellipsis and the tooltip includes “Move every passenger on this booking to the first ferry from Old Bridge Pier tomorrow morning”, “Free” and “Keep current seats”. Click it for `change`. Open `harborx unknown-en Alex` and check the ★ body, decorated title and themed Show ticket button. Click Show ticket for `pass`. Open `harborx long-en Alex` and check that the long title is presented without decorations. Click Decide later for `later`. Check one result per open.

## ultitools.ui.panel-pages

Keep the panel loaded. Set the client to zh_cn and use 20 ticks per second. Record continuously at 60 fps with click times and retain the console log. Run `harborm pages-zh Alex`. Double-click 下一步 at the same point about 100 ms apart. Require 行程 2 to stay put for a full second with no step2 action. Click 预订 once. About one second later expect 处理中… with 离开. At about three seconds after the click expect 行程 3. Press Esc and return to the world. Inspect every transition frame. All four screens must show the panel and there must be no world frame before Esc. Check one each of `VIEW … 1`, `ACTION … step1`, `VIEW … 2`, `ACTION … step2`, `VIEW … 3`, `RESULT … Closed[reason=PLAYER]` in order, with no step3 action. Restore en_us.

## ultitools.ui.panel-form

Run `harborx booking-en Alex` with the panel still loaded. Capture the dark Ferry booking panel with its drawn toggle, Deck arrows and Book below the fields. Type Oak, enable Round trip, cycle Deck to Upper, move Seats to the right endpoint (4) and click Book. Check one `submitted Oak true upper 4.0`. Reopen with the same command, capture the same decoration and controls, type Pine and click Cancel. Expect one `Closed[reason=PLAYER]` and no second submission. Return to the world.

## ultitools.ui.panel-delivery.neg-colors

With the same panel loaded, capture `harborx menu-en Alex` with the pointer off the buttons. Click Board ferry. Replace just `colors: {}` with the block below, keeping the URL unchanged.

```yaml
  colors:
    primary: "#563080"
    danger: "bad"
    warning: #224466
    primarry: "#563080"
```

Run `ul reload`, reopen and click Board ferry again. Repeat once. Expect only the second button’s left stripe to change, `Completed[value=service2]` each time and all three diagnostics on **each** reload.

- `Invalid panel color danger, expected #RRGGBB. Using default.`
- `Missing value for dialog-panel.colors.warning. Use a quoted '#RRGGBB'.`
- `Unknown dialog-panel.colors.primarry. Ignored.`

Restore `colors: {}`, reload and repeat. Compare the same non-text pixels against the original. Expect the default stripe, no such warning, no new PACK sequence or GET throughout.

## ultitools.ui.panel-delivery.neg-replaced

With the panel loaded and a free hotbar slot run `give Alex minecraft:stick 1`. Capture the stick and open the choice. Run `harborpack replace Alex` and accept if asked. Look for `STACK replace Alex`, GET /other.zip and SUCCESSFULLY_LOADED for `e5114821-37dd-4712-9043-7e06f7ffa514`. Capture the open screen after reload, click Go, verify the diamond icon and reopen for Stay.

Reconnect and verify a decorated choice again. While open run `harborpack clear Alex`. Check `STACK clear Alex`, the client's resource reload and disappearance of the panel artwork. Click Go and reopen for Stay. For each operation check readable words without boxes or exposed keys on both screens, one Go and one Stay and no second panel prompt. A removal status is not required. Disconnect to reset.

## ultitools.ui.panel-delivery.neg-decline

Join with Prompt, decline, select Go, then change dimension. For a safe test position use `gamemode spectator Alex` then `execute in minecraft:the_nether run tp Alex 0 100 0`. Wait for WORLD and select Stay. Expect plain choices, one DECLINED and no second prompt. Return via `execute in minecraft:overworld run tp Alex 0 120 0` and use a fresh test player for the next section. For a world change after an earlier Nether visit, start from the Overworld or reverse the dimensions.

## ultitools.ui.panel-delivery.neg-interrupted-form

1. With the player offline run `harborpack early Alex` and `tick rate 1`. The fixture opens the form once on join. Join and immediately select all in the text field and type Oak before the prompt. For a longer typing window, use the timed pause below on the isolated Paper JVM instead of the client, triggering on the first new `OPEN .*form-en Alex shown=` log line. Only this ordering case may pause Paper. Capture Oak, decline, capture Oak again and save without retyping. Restore `tick rate 20` immediately. Verify OPEN before WORLD and `submitted Oak` after DECLINED. If the prompt won the race, reset to Prompt and rearm. Only count a capture with the typed value visible before the prompt.
2. Join from a second fresh profile with Prompt. While the question is visible run `harborm form-en Alex`. Record the prompt staying visible for one second after OPEN. Decline within 200 ticks of the offer. Capture the form appearing, replace the name with Pine and save. Expect DECLINED before `submitted Pine`. Each client stays connected and has one submission and one panel decline.

## ultitools.ui.panel-delivery.neg-slow

Use a fresh client at 20 ticks per second. To delay the acknowledgement, set `client` to this test client's exact JVM PID. From the server directory start the following in a second shell immediately before joining as Alex.

```sh
tail -n 0 -F logs/latest.log | grep -m 1 'JOIN Alex ' | (
  read -r line || exit 1
  trap 'kill -CONT "$client"' EXIT
  kill -STOP "$client" || exit 1
  sleep 5
)
```

Require `WORLD Alex timeout=true` for the initial join. After resume accept and wait for SUCCESSFULLY_LOADED. Change worlds as in the decline case and select Go. Check a decorated answer and just one prompt, ACCEPTED and SUCCESSFULLY_LOADED for the panel across both WORLD events. Ensure the test client has resumed before exiting.

## ultitools.ui.panel-delivery.neg-download

Change the URL path to /missing.zip and reload. Join uncached, accept, verify GET 404 and FAILED_DOWNLOAD, dismiss the failure notice and select Go. Reset Prompt and reconnect the same UUID for Stay. Both choices are plain and the second join makes no offer. Switch to /retry.zip and reload. Reset Prompt, rejoin as the same UUID, accept the new question and verify GET 200, SUCCESSFULLY_LOADED and a decorated Go. Restore /panel.zip and reload.

## ultitools.ui.panel-delivery.neg-hash-pause

Use /wrong.zip, reload and join sequentially with four distinct UUIDs and uncached profiles. The first three accept, dismiss any failure notice and select Go. For each check GET 200, the differing SHA-1, client hash failure, panel FAILED_DOWNLOAD and a plain Go. After the third expect exactly one `Dialog panel downloads failed for three players. Offers paused until restart or a source change.` The fourth gets no offer and answers Stay on a plain choice. Restore /panel.zip, reload and reconnect the fourth. Accept once and verify GET 200 and SUCCESSFULLY_LOADED.

## ultitools.ui.panel-delivery.neg-merged

Set mode to `"merged"` and reload. In one client copy the printed merged.zip to the client's resourcepacks directory and enable it before connecting. Give a stick and verify the diamond icon and a decorated Go. Disconnect and use a second clean profile with no local pack. Verify readable words, no panel art or raw keys and a working Stay. Reconnect the equipped profile. Set mode to `"off"` and reload while online. Select Go immediately and Stay after rejoining. Both are plain and retain the diamond icon. Check no panel offer or GET for either mode. Disable the local pack and restore the mirror block.

## ultitools.ui.panel-delivery.neg-required

Stop Paper. Set these existing server.properties entries using the printed SHA-1 of other.zip, leaving the mirror running.

```properties
resource-pack=http://127.0.0.1:18715/other.zip
resource-pack-id=e5114821-37dd-4712-9043-7e06f7ffa514
resource-pack-sha1=<other.zip SHA-1>
require-resource-pack=false
```

Start and join with downloads enabled on a clean client. Verify GETs for other.zip and panel.zip, both packs in client reload logs, a stick with the diamond icon and a decorated Go. Set `require-resource-pack=true` while stopped and repeat on another clean client. Expect the marker icon, GET /other.zip only, `Server pack required or panel pack ID in use. Use dialog-panel.mode merged with your own pack.`, no panel status and a plain Stay. Restore the original properties while stopped. Close the clients and stop the mirror.

## ultitools.ui.client-versions

Compare a 26.4.1 client with a 26.3 client page by page. First check both shader sets without a client, from the repository root:

```sh
python3 -B src/test/fixtures/dialog-panel/control/compile.py target/ultitools-dialog-controls-2.zip /path/to/26.3/client.jar /path/to/26.4.1/client.jar
```

Use two clean servers with the same candidate and fixtures: Paper 26.3 build 258 for the 26.3 client, and Paper 26.4.1 build 103 for the 26.4.1 client. Do not run `serve.sh`. Set this section on both, so that the server itself delivers both packs on the game port:

```yaml
dialog-panel:
  self-host: true
  mode: "auto"
  url: ""
  controls: "auto"
  controls-url: ""
  colors: {}
```

Make the player an operator. Run `harborx route-en Alex`, click Go and reconnect. Accept the prompt and wait for two `PACK Alex <pack id> SUCCESSFULLY_LOADED` lines. The HarborExternal fixture writes them to the server console and `logs/latest.log`. The client log does not have them. The ids are panel `34a5b37c-78cd-4705-bb56-9050bda39764` and controls `1b932d31-dc5a-45c7-82d0-951cd7e11cf4`. Then do the same once more on the 26.4.1 client with an empty download cache, and add the server by its IP address, for example `127.0.0.1:25565`, instead of a host name. That client appends the typed address to the host name that it sends. Expect the same two lines, and no `No GitHub panel pack on snapshot builds.` Search the client log for `shader` and keep the lines. A failed compilation names the file.

Set the window to 1280×800 and GUI scale 3. On each client take the captures below with the pointer in the same place, and name them `<client>-<number>.png`. Move the pointer off all controls unless a step says otherwise.

1. `/ul` as the player. Capture the server page, then open HarborExternal and capture it. Close it with Escape.
2. `harborx menu-en Alex`. Capture, hover Board ferry and capture again. Click it for `Completed[value=service2]`.
3. `harborm friends-en Alex`. Capture the ten heads. Click Pine for `Completed[value=Pine]`.
4. `harborm scroll-en Alex`. Capture the top, scroll to the end and capture. Click the last stop for `Completed[value=stop20]`.
5. `harborx confirm-en Alex`. Capture. Press Tab until Keep warp has the white outline and capture. Click Keep warp for `Completed[value=false]`.
6. `harborx notice-en Alex`. Capture. Click Got it for `Completed[value=ACK]`.
7. `harborx fields-en Alex`. Capture the top. Hover Round trip 1 and capture. Scroll by one notch and capture with Boat name 1 partly cut off. Scroll to the end and capture. Click Save for `Completed[value=saved Oak 1 | Line | true | lower | 2.0 | Oak 2 | Line | false | lower | 2.0]`. Open it again, drag Seats 1 to 1, 2, 3 and 4 and capture each: the handle covers neither the label nor the value. This form is too long for a card on 26.4.1, so the two clients differ here. 26.3 shows a card that scrolls. 26.4.1 shows a panel from the top to the bottom of the window, with the title and the warning button in its header and the scroll bar inside its right border. Then run `harborx survey-en Alex`, which has validation, sliders of every width, a five-line field and a button below Submit. Capture it after every notch. At each scroll position the panel and every label are visible, each text field has the same color, border and rounded corners, no character count shows, the sliders are filled to both ends, with the label at the left and a readable value at the right end, and Submit has a black border on all four sides once it is fully in view. Only a field whose own label has scrolled away shows the panel color inside its border. Click Captain and capture the cursor. Clear it, click Send and capture the red message at the top. Type Oak in Captain and click Send for `sent Oak 12.0`. Repeat both pages at 1280×720, and the `survey` page as `dark-en`. Set the window to 1366×768 and GUI scale 2, run `harborx gray-en Alex` and capture every notch: the panel is an even dark gray without lighter or transparent areas. Run `harborx graybook-en Alex`: Leave is a solid light gray button from its top to its bottom. Return to 1280×800 and GUI scale 3.
8. `harborx booking-en Alex`. This form has a text field, a switch, a choice and a slider, and is short enough for the drawn style on both clients. It is a plain form, so its text field is dark with light text, unlike the light fields of number 7. Capture it. Set the window to 1280×720, where the form scrolls by 15 pixels, capture the top and the end, and check that the card, the field background and every border stay complete. Return to 1280×800. Type Oak, drag Seats to the right end and capture. Click Book for `submitted Oak false lower 4.0`. Open it again, type `a@b.co`, hover the field and capture. On 26.4.1 the client itself colors this text red and adds a red tooltip, and both stay after the text changes. That is the only expected difference between the clients. Click Cancel.
9. `harborx smooth-en Alex`. Record two seconds, then capture. The ring, the pie, the line and the plate corners are smooth, the spinner turns and the highlight crosses its whole strip. Repeat at GUI scales 1, 2 and 4, then return to 3. Leave with Escape.
10. `harborx pixels-en Alex`. Capture the flag, both diamonds and the head. Click Continue for `Completed[value=continue]`. These are drawn pictures and item icons. For images from a module's own image pack use the row `ultitools.ui.image-delivery`, which needs an HTTPS host.
11. In the world, place a named armor stand behind a block, look at its name through the block and next to it, and capture both. This checks the text that the same shader draws outside dialogs.

Put the two captures of each number side by side. Apart from number 7, report every difference in text, color, position, outline or missing part, not only a general verdict.

For the rows `.controls-declined` and `.neg-merged-old`, repeat captures 8 and 9 on the 26.4.1 client with the settings of the row. For `.viaversion`, repeat captures 2, 7, 8 and 9 with the 26.4.1 client on the 26.3 server.
