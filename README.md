# Base Scout Route

A client mod for **Fabric, Minecraft Java 26.3** (for 26.4, use version 1.31.0 or newer): a route planned on the [Base Scout](https://github.com/ddehaas78/Base-Scout) site shows in game. The next stop is at the top of the screen with the game's arrow turned towards it, and reaching it moves on to the next one.

**Download**: the `.jar` of each version is on the [Releases](https://github.com/ddehaas78/BaseScout-Route/releases) page.

## How to use it

1. On the site, plan a route on the Seed map (or the Spot finder map), then press **Mod** in the Route panel (not **Copy**, which copies the route as text to read).

   ![A route planned on the site, with the Mod button in the Route panel](docs/site-mod.png)

2. In game, open the chat, paste (Ctrl+V) and press Enter: what the site copied is the whole command `/route paste B2…`.
   A long route (more than about 16 stops: the chat stops at 256 characters) is copied as a long code instead: type `/route paste`, a window opens, paste the code in it (Ctrl+V) and press Enter.

   ![The window that /route paste opens](docs/window.png)

3. The next stop shows at the top of the screen (or wherever you put it with `/route edit`): the game's arrow (the bow's) turning smoothly towards it as you look around, its number, its name and how far it is (and the height to reach, `Y -51`, when the site gives it: strongholds, ancient cities, trial chambers, fortresses, bastions, ocean monuments, End cities and ships; then the distance counts the height too). A beacon beam of the box's colour stands at the stop, so you can see it in the world, or a square on the ground above it: once the stop is within your render distance.

   ![The next stop at the top of the screen](docs/hud.png)

4. Within 10 blocks of a stop (across; for a stop with its height, within 10 blocks in height too; change this distance from 5 to 50 with `/route gui` › Display), the route moves on to the next one, with a message in the chat. At the last one: "Route done!". In another dimension than the route's, the top of the screen says where to go; in the Nether with an Overworld route (or the other way round), it points to the same spot there (÷ 8 or × 8) with its coordinates.

## Commands

| Command | What it does |
|---|---|
| `/route` | Shows the help. |
| `/route paste` | Opens a window to paste a route code in (any length), then Enter or **Load the route**. |
| `/route paste <code>` | Loads the route at once. This is what the site's **Mod** button copies for a route that fits in the chat. |
| `/route next` | Skips the stop: goes on to the next one. |
| `/route back` | Goes back to the stop before. |
| `/route list` | Lists every stop in the chat: the ones done in grey (✔), the next one in yellow (➜) with how far it is, the others with the length of each leg (+695). |
| `/route hide` | Hides the top of the screen. |
| `/route show` | Shows them again. |
| `/route edit` | Opens a window to change the box at the top of the screen: drag it with the mouse wherever you want it (near the middle of the screen it snaps to the centre, and the middle line turns green), drag one of its corners (the small white squares) to make it bigger or smaller (or the wider handle in the middle of its top or bottom, to resize it around its middle), and pick its text's colour on the colour wheel (with a brightness bar next to it). Drag the bar under the wheel to set the opacity of its background, from 0 % (none) to 100 %. The squad-message card (see Team) is there too: drag it, resize all of it with a corner, stretch it with the middle handles (the sides: wider; the top or bottom: room for more lines), and the **Design** button picks Tooltip, Dark, Colour bar, Parchment, Recipe toast or Terminal; **Chat notice** turns it on or off. **Reset** puts the box back at the top middle, normal size, yellow, with its usual background, and the card in the bottom right corner; **Done** or Esc closes. All of it is kept. |
| `/route save <name>` | Keeps the route under that name (with where you are in it). |
| `/route load` | Lists the saved routes: click one to load it. |
| `/route load <name>` | Loads a saved route (Tab suggests the names). |
| `/route delete <name>` | Deletes a saved route. |
| `/route team accept <name>` · `/route team decline <name>` | Answers a squad invite (the chat's [Accept] / [Decline] run them). |
| `/route gui` | Opens the settings window: the route's keys (with a button doing each one), what is shown, **Edit the box** (see below), and the **Saved routes** tab: save the route under a name, load or delete a saved one. On its **Route** page, ✔ and names show who in your squad reached each stop (kept for each route); **Clear marks** (click twice) removes them; click a stop's row for its details. The **Team** page has your friends and squad, and **Squad chat** sends short messages to the squad. |
| `/route share` | Sends the route, with its name, to everyone in your squad (by private message, nothing in the public chat): they get **Load it** on their Team page. Needs a squad. On the Team page, **Share** on a member's row sends it to that member only. |
| `/route clear` | Deletes the route. |

**Keys**: `/route gui` opens the mod's own settings window. So does a key you can pick in **Options › Controls › Key Binds › Base Scout Route** (none at first), and, with [Mod Menu](https://modrinth.com/mod/modmenu) 22.0.0 or newer, the mod's config button. In it: a key for next stop, stop before, and show / hide, alone or with Ctrl / Shift / Alt (for example Ctrl + Shift + L). Click an action, then press the keys; **Clear** takes the key off; none is set at first. Below them, the first button picks the stop's mark: **Beam**, **Square** (on the ground, when it's loaded) or **No mark**, and **Number**, **Name**, **Distance** and **Y** choose what the box shows (the same spot in the other dimension always shows). **Edit the box** opens `/route edit` from there (place, size, colour) (in a world), and **Done** in it comes back to the keys. A key used by the route does nothing else in the game, so a combo is safer than a key alone.

![/route list in the chat](docs/list.png)

Each server (by its address) and each single-player world (by its name) keeps its own route: joining one brings its route back, and a server or world that never had one starts with none. The route, the saved routes and the box's place, size and colour are kept in `config/basescout-route.json` (in the `.minecraft` folder), so it is still there after quitting the game.

## Install

Fabric Loader 0.20.1 or newer and Fabric API for 26.3, then the mod's `.jar` in `.minecraft/mods/`. The mod only shows things on your screen. The only things it sends to the server are, if you use the Team features, private `/msg` messages to your friends and squad (invites, routes, the stops you reach, squad chat); check that the server you play on allows waypoint mods.

**Language**: `/route gui` has two small buttons at the top right, **EN** and **FR**. The darker one is the language in use; until you click one, the mod follows the game's language (French if it is French, English otherwise). The choice is saved. Commands and the messages sent to your squad do not depend on it.

**Update check**: the first time you join a world in a game session, the mod asks Modrinth (api.modrinth.com) whether a newer version of it is out. It sends only that version request (the mod's and Minecraft's versions, the loader), no personal data; as with any web request, Modrinth sees your IP address. To turn it off: `/route gui` › **Sounds and tips** › **Update check: OFF**, then no request is made.

## The codes

- short, for the chat: `B2` + `o` / `n` / `e` (Overworld, Nether, End) + `:` + the stops `x,z,key` separated by `;`, x and z in base 36, `key` the site's structure key (none for a point of the map); `x,z,key,y` for a deep stop (its height, base 36 too). The names shown in game come from the keys (English).
- long: `BSR1:` then base64 of `{"dim": 0 | -1 | 1, "stops": [[x, z, name, y or null, key], …]}`: the name is in the site's language, `y` is the height of a deep stop, `key` is the structure's key (the mod then uses its own English name for it, so the tips and the French names work in any language; without it the site's name is used).

## Build

- **On GitHub**: `.github/workflows/build.yml` builds it on every push (the `.jar` is under **Artifacts** in the **Actions** tab). Pushing a tag such as `v1.3.0` (the same number as `version=` in `gradle.properties`) also publishes it on the Releases page.
- **On a computer with Java 25**: `gradlew build` (Windows) or `./gradlew build`; the `.jar` lands in `build/libs/`.
- **On Modrinth**: for a `v…` tag, the GitHub build also runs `./gradlew modrinth` (Modrinth's Minotaur plugin), which uploads the version to the Modrinth project named by `modrinth_id` in `gradle.properties`. It needs a Modrinth token with the "Create versions" scope, kept as the `MODRINTH_TOKEN` secret of this GitHub repository. The version's notes on Modrinth are its row in the **Versions** table below, so write that row before the tag.

Made from Fabric's example mod (FabricMC/fabric-example-mod, branch 26.3). Everything is in `src/main/java/fr/basescout/route/BaseScoutRoute.java` (and `ModMenuHook.java` for Mod Menu's config button, `mixin/KeyboardHandlerMixin.java` for the keys); the screenshots of this page are in `docs/`.

## Versions

| Version | Changes |
|---|---|
| 1.29.10 | `/route edit` has a panel on the left now (Top box and Chat cards), so the middle of the screen stays free to place the boxes (the small **>** button moves the panel to the right side). The top box's pointer has no square behind it any more, and there is the same gap after it as between the number and the name |
| 1.29.9 | **The box at the top has designs too**: in `/route edit`, the **Box** button picks Classic (as before), Tooltip, Dark, Colour bar, Parchment, Recipe toast or Terminal. New **Pointer** button: the game's arrow (bigger now), the game's compass or a point |
| 1.29.8 | Fixed: the box at the top (where to go) no longer disappears for half a second when you close the `/route gui` or `/route edit` window. New **Card time** setting (3, 5 or 10 seconds) on the Sounds and tips page for the squad message cards |
| 1.29.7 | Routes copied from the site in another language (long codes) now keep the structure's English name, so the stop tips and the mod's French names work whatever language the site was in |
| 1.29.6 | Squad message cards: no shadow under the text on the light designs (Parchment and Recipe toast), so it is sharper |
| 1.29.5 | **Squad message cards**: 6 designs to pick in `/route edit` (the **Design** button): Tooltip, Dark, Colour bar (the player's colour down the left), Parchment (the map's paper), Recipe toast and Terminal. Stone is gone; your design goes back to Tooltip once, pick it again |
| 1.29.4 | Team: each friend in your list has a **Share** button too, to send them your route (they get **Load it** on their Team page). A friend receives it only if you are in their friends too. Everyone should update |
| 1.29.3 | `/route gui` is tidier: **Keys** has columns (Action, Key, Clear, Try) and a **Window** part; **Display** has **Stops**, **Box shows** and **Box**; **Sounds and tips** has **Alerts**, **Squad** and **Other**. What each button does no longer takes room on the page: rest the mouse on it for half a second. The squad message card no longer says "Squad chat". The squad chat is emptied when you leave your squad (or are removed) and when you leave the server. **Share** (the command and the button of a saved route) now sends the route to your squad by private message instead of the public chat, and each squad member has their own **Share** button on the Team page. New: **Message sound** turns off the pling of a squad message (invites and routes keep theirs) |
| 1.29.2 | **Squad messages pop up**: when someone in your squad writes in the squad chat, a small card (the mod's picture in black and white, their name in their colour, the message) shows at the bottom right for 5 seconds, up to 3 at once. A long message goes on several lines (4 at most, then "..."). In `/route edit` you move the card, resize all of it with a corner, stretch it with the middle handles (wider, or room for more lines) and pick its design (Tooltip, Stone or Dark). **Chat notice** in `/route edit` and in `/route gui` › Sounds and tips turns it off |
| 1.29.1 | **French** for Minecraft 26.3, like 1.31.0 does for 26.4: the whole mod in English or French, two buttons **EN** and **FR** at the top right of `/route gui`; until you pick one, it follows the game's language. Nothing else changes |
| 1.31.0 | **French**: the whole mod (window, box, chat lines, tips) in English or French. Two buttons, **EN** and **FR**, at the top right of `/route gui` (any page) switch it; until you pick one, it follows the game's language. Commands stay `/route …`. Squad members can use different languages |
| 1.30.1 | **Minecraft 26.4 and 26.4.1** (Fabric Loader 0.20.1 or newer, Fabric API for 26.4; Mod Menu 22 for its config button). Nothing else changes. For Minecraft 26.3, keep version 1.29.0 |
| 1.29.0 | `/route edit`: the box snaps to the middle of the screen as you drag it, with a line that turns green, so you can move it lower and keep it centred. `/route gui` is a little taller, with a space above **Clear route** |
| 1.28.0 | **Arrival distance**: drag the bar on the Display page of `/route gui` to choose how close counts as reaching a stop (5 to 50 blocks, 10 as before). Team: **Auto-share route** can be set before you invite anyone |
| 1.27.0 | `/route gui` updates while it is open. **Squad chat**: the whole page, the last 100 messages, scroll with the mouse wheel; 3 messages in 3 seconds means a 5-second wait. **Route** page: click a stop for its details. A chat line tells you when a newer version is on Modrinth (**Update check** in Sounds and tips turns it off) |
| 1.26.0 | Team: a **Squad chat** page in `/route gui` (not in the game chat). The leader can turn on **Auto-share route** so newcomers get it. Each member has their own colour. Log back in within 30 minutes and you are taken back into your squad. **Block** on an invite ignores that player's invites, routes and messages (**Unblock** on the Team page). `/route edit`: the background's opacity is now a bar you drag. Everyone in the squad should update |
| 1.25.0 | `/route edit`: **-** / **+** set how see-through the box's background is (0 to 100 %; the text and arrow stay as they are). Team: the squad's ✔ marks are kept for each route, so they come back after a restart; **Clear marks** on the Route page (click twice) removes this route's |
| 1.24.1 | Team: someone who logs off leaves the squad (the others are told; a leader logging off hands it to the next A to Z), and nothing is sent to players who aren't online, so no more "No player was found" |
| 1.24.0 | Team: **Send route to squad** goes only to those who don't have your route yet, with its name (saved routes keep theirs); a route received shows on the Team page (**Load it** / **Ignore**, ✉ on the Team tab), not in the chat. The Team page lists the squad apart from your friends: who has your route, the last stop each reached. Whoever starts a squad leads it (inviting someone doesn't make you leader): the leader can **Kick** (click twice); if the leader leaves, the next one A to Z leads. F9 now really opens `/route gui` (1.23.0's F9 was set right on the first world joined) |
| 1.23.0 | Team: **Send route to squad** (they get [Load it] in the chat), and on the Route page, ✔ and the names of the squad members who reached each stop. Both can be turned off in Sounds and tips (Squad routes, Squad marks). F9 opens `/route gui` by default |
| 1.22.0 | `/route gui` › **Team**: add your friends who have the mod, invite them to your squad (they get [Accept] [Decline] in the chat, or on their Team page), leave the squad. When someone in the squad reaches a stop, the others get a message and a sound. It goes by private message (`/msg`), which the mod keeps out of the chat; nothing is needed on the server |
| 1.21.3 | MIT licence, in the mod and on GitHub, the same as on Modrinth |
| 1.21.2 | Saved routes: **Rename** turns the name into a box; type the new one, then **OK** or Enter (Esc cancels) |
| 1.21.1 | `/route gui` › Keys: **Open this window**, the same key as in Options › Controls (change one, the other follows). Saved routes: the stop count no longer runs under Load |
| 1.21.0 | `/route gui`: a **Route** page (every stop with its coordinates, height, distance and direction, done ones greyed, **Go** to make one the next stop, a tip about the next structure, **Paste a route**); saved routes can be shared in the chat and renamed (to the name typed above); the box hides 5 seconds after the route is done |
| 1.20.0 | `/route gui` redone: a sidebar with 4 pages (Keys, Display, Sounds and tips, Saved routes), Clear route and Done under it, ON / OFF in green and red |
| 1.19.1 | `/route gui`: a **Clear route** button beside the tabs (click it twice) |
| 1.19.0 | A bell when you reach a stop, a chime and a message when the next stop comes into your render distance, and, far in the Overworld, the Nether's shorter way in the box (`via the Nether 212`). Each can be turned off in `/route gui` (Ding, Close alert, Nether tip) |
| 1.18.0 | `/route gui` has two tabs. **Keys and display**: a Next / Back / Hide button beside each key. **Saved routes**: save the route under a name, and the saved ones with Load and Delete (click Delete twice) |
| 1.17.1 | The beam and the square stop at your render distance (Options › Video), even where the game keeps chunks loaded further |
| 1.17.0 | The beam and the square show only once the stop is within the render distance, where it really is. More stops carry their height from the site (v142): strongholds, nether fortresses, bastions, ocean monuments, End cities and End ships |
| 1.16.0 | The beam is a beacon's, so it shows with shaders too. `/route gui`: the stop's mark is a beam, a square on the ground, or none; the window no longer blurs the game, and the box shows sharp above it. A deep stop's distance counts the height too |
| 1.15.0 | One route per server or world: joining one brings back its own route (a server or world that never had one starts with none; the first one you join keeps the route you had) |
| 1.14.0 | The mod has its icon. `/route gui`: turn the beam off, and choose what the box shows (the stop's number, name, distance, height) |
| 1.13.0 | `/route gui` is now the settings window (keys, Edit the box) and the old `/route gui` is `/route edit`. A key in Controls (none at first) opens the settings window. `/route edit`: a wider handle in the middle of the box's top and bottom resizes it around its middle |
| 1.12.0 | The keys window (`/route keys`, Mod Menu's config button) has an **Edit the box** button that opens `/route gui`; its Done comes back to the keys |
| 1.11.0 | `/route gui`: small white squares on the box's corners, drag one to resize it (the opposite corner stays put), instead of the handles on its sides |
| 1.10.0 | The keys have their own window (`/route keys`, or Mod Menu's config button) instead of the game's Controls, and can be combos such as Ctrl + Shift + L. Keys picked in Controls with 1.9.x are not carried over: pick them again |
| 1.9.1 | Fix: with 1.9.0, clicking in menus (Back to Game, closing a screen) failed with an error, because its keys were set to a key the game no longer knows. The keys now start with no key, the game's way |
| 1.9.0 | Keys (Controls › Key Binds, or Mod Menu's config button) for next stop, stop before, show / hide. `/route save`, `/route load`, `/route delete`: routes kept by name. `/route share`: the route in the chat, with a link to load it for the players who have the mod. A beam at the next stop. Ancient cities and trial chambers: the height to reach, and the stop counts only within 10 blocks in height too (the site sends it from v141) |
| 1.8.0 | In the Nether with an Overworld route (or the other way round), the box points to the same spot in that dimension (÷ 8 or × 8) and shows its coordinates, instead of only saying to go back |
| 1.7.1 | Smaller arrow |
| 1.7.0 | Smaller grey box, tight around the arrow and the text. `/route gui`: handles on the box's sides to resize it (half to three times its size), and a colour wheel for its text |
| 1.6.0 | `/route gui`: drag the box at the top of the screen wherever you want it (Reset puts it back at the top middle); the arrow in it is a bit smaller |
| 1.5.0 | The arrow at the top of the screen is the game's own arrow (the bow's), turned towards the stop; no more angle in the text |
| 1.4.0 | The arrow at the top of the screen is a raised, shaded green arrow that turns smoothly towards the stop (it had 8 directions), with how much to turn (`35° right`). No more line of particles |
| 1.3.0 | Blue flames instead of small white particles, on top of the ground along the way (they were at chest height, under the ground on a slope). `/route list` and the messages in colour: done, next, the others, each leg's length |
| 1.2.0 | `/route paste` alone opens a window to paste a code of any length (the chat stops at 256 characters); the clipboard and `basescout-route.txt` are no longer read |
| 1.1.0 | `/route paste` followed by the code: the site's Mod button copies the whole command, to paste in the chat. Short code `B2…` (names in English) |
| 1.0.1 | Runs with Fabric Loader 0.19.3 or newer, like Fabric API 26.3 (1.0.0 asked for 0.20.1) |
| 1.0.0 | `/route paste`, the next stop on screen, a line of particles, `next` / `back` / `list` / `hide` / `show` / `clear` |

## Licence

MIT: see [LICENSE](LICENSE).
