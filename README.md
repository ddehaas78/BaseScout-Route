# Base Scout Route

A client mod for **Fabric, Minecraft Java 26.3**: a route planned on the [Base Scout](https://github.com/ddehaas78/Base-Scout) site shows in game.

1. On the site, plan a route on the Seed map (or the Spot finder map), then press **Mod** in the Route panel: the command `/route paste B2…` is copied.
2. In game, open the chat, paste it (Ctrl+V) and press Enter. The next stop shows at the top of the screen (an arrow as you face, its number, name and distance) and a line of particles leads to it. Within 10 blocks of it, the route moves on to the next one.
3. `/route next` and `/route back` skip a stop or go back one, `/route list` lists them, `/route hide` / `/route show`, `/route clear`. The route is kept in `config/basescout-route.json`.

A route too long for the chat (256 characters, about 16 stops) is copied as a long code instead: type `/route paste` alone, a window opens, paste the code in it (Ctrl+V) and press Enter. The window takes any code, short or long, of any length.

The codes:
- short, for the chat: `B2` + `o` / `n` / `e` (Overworld, Nether, End) + `:` + the stops `x,z,key` separated by `;`, x and z in base 36, `key` the site's structure key (none for a point of the map). The names shown in game come from the keys (English).
- long: `BSR1:` then base64 of `{"dim": 0 | -1 | 1, "stops": [[x, z, name], …]}`, names in the site's language.

## Install

Fabric Loader 0.19.3 or newer (the same as Fabric API for 26.3) and Fabric API for 26.3, then the mod's `.jar` in `mods/`. The mod only shows things on your screen and sends nothing to the server; check that the server you play on allows waypoint mods.

## Build

- **On GitHub**: `.github/workflows/build.yml` builds it on every push. Open the repository's **Actions** tab, then the latest **Build** run: the `.jar` is under **Artifacts**.
- **On a computer with Java 25**: `gradlew build` (Windows) or `./gradlew build`; the `.jar` lands in `build/libs/`.

Made from Fabric's example mod (FabricMC/fabric-example-mod, branch 26.3). Everything is in `src/main/java/fr/basescout/route/BaseScoutRoute.java`.

## Versions

| Version | Changes |
|---|---|
| 1.2.0 | `/route paste` alone opens a window to paste a code of any length (the chat stops at 256 characters); the clipboard and `basescout-route.txt` are no longer read |
| 1.1.0 | `/route paste` followed by the code: the site's Mod button copies the whole command, to paste in the chat. Short code `B2…` (names in English) |
| 1.0.1 | Runs with Fabric Loader 0.19.3 or newer, like Fabric API 26.3 (1.0.0 asked for 0.20.1) |
| 1.0.0 | `/route paste`, the next stop on screen, a line of particles, `next` / `back` / `list` / `hide` / `show` / `clear` |
