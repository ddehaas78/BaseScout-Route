package fr.basescout.route;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.brigadier.arguments.StringArgumentType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;

import static fr.basescout.route.Lang.colon;
import static fr.basescout.route.Lang.fr;
import static fr.basescout.route.Lang.tr;
import static fr.basescout.route.Lang.trf;

/**
 * A route planned on the Base Scout site, in game. The site's Mod button copies the command /route paste B2o:x,z,key;...
 * (B2, then o / n / e for the dimension, then each stop: x and z in base 36 and the structure's key), short enough for
 * the chat; a route too long for it is copied as BSR1: then base64 of {"dim": 0 | -1 | 1, "stops": [[x, z, name, y or null, key], ...]}:
 * /route paste alone opens a window to paste it in (no length limit there). The next stop shows at
 * the top of the screen with the game's arrow turned towards it and its distance, and reaching it (10 blocks)
 * moves on to the one after. /route edit moves that box anywhere on the screen (dragged with the mouse), resizes it
 * (its corners) and picks its text's colour (a colour wheel). A beam of that colour (a beacon's, so shaders draw it), or a square on the ground, marks the next stop. A deep
 * stop (ancient city, trial chambers) has its height too: B2…:x,z,key,y, or [x, z, name, y]; it counts as reached
 * within 10 blocks in height as well. /route gui (or Mod Menu's config button, or its key in Controls): a key or combo (Ctrl + Shift + L) for next
 * stop, stop before, show or hide, caught by mixin/KeyboardHandlerMixin.
 * /route save, /route load: routes kept by name. Nothing is sent to the server, except what /route share writes in the
 * chat (the route's command, which the mod turns into a link to click for the players who have it).
 */
public class BaseScoutRoute implements ClientModInitializer {
	private static final Logger LOG = LoggerFactory.getLogger("basescout_route");
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("basescout-route.json");
	private static int arrive = 10;   // (/route gui) blocks from a stop that count as reaching it, 5 to 50

	record Stop(int x, int z, String name, Integer y) {   // y: the height to reach, null when it doesn't matter
		Stop(int x, int z, String name) {
			this(x, z, name, null);
		}
	}

	record Route(String dim, List<Stop> stops) {}

	/** The site's structure keys (js/01-core.js) and their names. */
	private static final Map<String, String> NAMES = Map.ofEntries(
			Map.entry("ancient", "Ancient city"), Map.entry("bas_bridge", "Bastion (bridge)"), Map.entry("bas_hoglin", "Bastion (hoglin stables)"),
			Map.entry("bas_treasure", "Bastion (treasure)"), Map.entry("bas_units", "Bastion (housing)"), Map.entry("camp", "Abandoned camp"),
			Map.entry("coralreef", "Coral reef"), Map.entry("endcity", "End city"), Map.entry("endship", "End city with a ship"),
			Map.entry("fortress", "Nether fortress"), Map.entry("fossil", "Fossil"), Map.entry("gateway", "End gateway"),
			Map.entry("gatexit", "Gateway exit"), Map.entry("geode", "Amethyst geode"), Map.entry("hut", "Witch hut"), Map.entry("igloo", "Igloo"),
			Map.entry("jungle", "Jungle temple"), Map.entry("mansion", "Woodland mansion"), Map.entry("mineshaft", "Mineshaft"),
			Map.entry("monument", "Ocean monument"), Map.entry("nportal", "Ruined portal"), Map.entry("outpost", "Pillager outpost"),
			Map.entry("portal", "Ruined portal"), Map.entry("pyramid", "Desert pyramid"), Map.entry("retgate", "End gateway"),
			Map.entry("ruins", "Ocean ruins"), Map.entry("shipwreck", "Shipwreck"), Map.entry("stronghold", "Stronghold"),
			Map.entry("trail", "Trail ruins"), Map.entry("treasure", "Buried treasure"), Map.entry("trial", "Trial chambers"),
			Map.entry("village", "Village"), Map.entry("well", "Desert well"));

	private static final List<Stop> STOPS = new ArrayList<>();
	private static int next = 0;   // the stop to go to
	private static String dim = "minecraft:overworld";
	private static boolean shown = true;
	private static Screen pending = null;   // /route paste alone, /route gui, /route edit: the window opens on the next tick (the chat closes first)
	private static float hudX = -1, hudY = -1;   // where the box is: its middle across and its top, as parts of the screen (-1: top middle)
	private static float hudScale = 1;   // the box's size (0.5 to 3)
	private static int hudColor = 0xFFFF55;   // its text's colour (yellow)
	private static final String[] BOX_STYLES = { "Classic", "Tooltip", "Dark", "Colour bar", "Parchment", "Recipe toast", "Terminal" };
	private static final int[] BOX_PAD = { 0, 3, 2, 2, 6, 4, 2 };   // the room each style's frame takes around the box's content
	private static final String[] POINTERS = { "Arrow", "Compass", "Point" };
	private static boolean panelRight = false;   // /route edit's panel: on the left (default) or on the right
	private static int boxStyle = 0;   // the top box's look: the same ones as the cards, and Classic (a shaded background in the text's colour)
	private static int pointer = 0;   // 0 the game's arrow, 1 the game's compass, 2 a point
	private static Boolean compassPictures;   // are the game's compass pictures there (checked once)
	private static int noticeSecs = 5;   // how long a squad message card stays: 3, 5 or 10 seconds
	private static boolean msgSound = true;   // the pling for a squad message
	private static final String[] NOTICE_STYLES = { "Tooltip", "Dark", "Colour bar", "Parchment", "Recipe toast", "Terminal" };
	private static boolean notice = true;   // a card in the screen's corner for each squad message
	private static int noticeStyle = 0;   // 0 tooltip, 1 dark, 2 colour bar, 3 parchment, 4 recipe toast, 5 terminal
	private static float noticeX = -1, noticeY = -1;   // the cards' bottom right corner, as parts of the screen (-1: the corner of the screen)
	private static float noticeScale = 1;   // the cards' size (0.5 to 3)
	private static int noticeW = 150, noticeLines = 4;   // a card's width at size 1 (90 to 300) and its most lines of text (1 to 8)
	private static int noticeL, noticeT, noticeCW, noticeCH;   // the card as /route edit last drew it (gui pixels)
	private record Notice(String who, String text, long at) {}
	private static final List<Notice> NOTICES = new ArrayList<>();   // the cards on the screen now, the newest last
	private static int hudBg = 0x90;   // its background's opacity (0 none, 255 solid)
	private static int boxL, boxT, boxW, boxH, baseW, baseH;   // the box as last drawn (gui pixels) and at size 1, to grab it in /route gui
	private static String code = null;   // the code the route was loaded from (for /route share)
	private static final Map<String, JsonObject> SAVED = new LinkedHashMap<>();   // /route save: routes by name
	private static final Map<String, JsonObject> WORLDS = new LinkedHashMap<>();   // the route of each server or world, switched to on joining it
	private static String world = null;   // the server or world played now (its key in WORLDS)
	private static final Pattern SHARED = Pattern.compile("/route paste (B2[one]:[0-9a-z,;_\\-]+|BSR1:[A-Za-z0-9+/=]+)");
	private static final List<String> INCOMING = new ArrayList<>();   // route codes seen in the chat: a link to click goes under them
	/** A key and the Ctrl / Shift / Alt held with it; name: how the key is written (from the game, when it was picked). */
	record Combo(int key, boolean ctrl, boolean shift, boolean alt, String name) {
		String text() {
			return (ctrl ? "Ctrl + " : "") + (shift ? "Shift + " : "") + (alt ? "Alt + " : "") + name;
		}
	}

	private static final String[] ACTIONS = { "Next stop", "Stop before", "Show / hide the route" };
	private static final Combo[] COMBOS = new Combo[3];   // the keys of the actions above, null: none (the start)
	private static int held = -1;   // the key being held: its repeats don't count again
	private static KeyMapping keyGui;   // Options > Controls: opens /route gui (F9 at first)
	private static int mark = 0;   // at the next stop (/route gui): 0 a beam, 1 a square on the ground, 2 nothing
	private static boolean ding = true, closeAlert = true, netherTip = true;   // (/route gui) a bell on reaching a stop, a chime when it comes into the render distance, the Nether's shorter way in the box
	private static Stop closeSaid = null;   // the stop the chime was for
	private static final List<String> FRIENDS = new ArrayList<>();   // (/route gui > Team) players with the mod
	private static final Set<String> SQUAD = new LinkedHashSet<>(), INVITED = new LinkedHashSet<>(), INVITES = new LinkedHashSet<>();   // the squad, invites sent and not answered, invites received
	private static final ArrayDeque<String> OUTBOX = new ArrayDeque<>();   // /msg commands to send, one every half second (servers dislike bursts)
	private static int outWait = 0;
	private static final Pattern TEAM = Pattern.compile("BSR! (invite|join|decline|squad|leave|reached|route|have|kick|say|rejoin) ([A-Za-z0-9_]{1,16})(?: (.*))?");
	private static final Map<String, Map<String, Set<String>>> SQUAD_DONE = new LinkedHashMap<>();   // by route (its code's hash): the stops ("x,z") each squad member reached
	private static boolean squadRoutes = true, squadMarks = true;
	private static String routeName = null;   // the route's name, when saved or loaded under one (sent with it to the squad)
	private static final Map<String, String> HAVE = new LinkedHashMap<>();   // the route each squad member has (its code's hash)
	private static final Map<String, String[]> ROUTES_IN = new LinkedHashMap<>();   // routes the squad sent: member -> { code, name }
	private static final Map<String, String> LAST = new LinkedHashMap<>();   // the last stop each squad member reached (this session)
	private static String leader = null;   // the squad's leader: who started it (only they can kick); someone else inviting doesn't change it
	private static String haveSent = null;   // our route's hash, as last told to the squad
	private static int haveWait = 0;
	private static final Set<String> BLOCKED = new LinkedHashSet<>();   // players whose invites, routes and chat are ignored
	private static boolean autoShare = false;   // the leader's: newcomers get the route
	private static final Set<String> OWED = new LinkedHashSet<>();   // newcomers to send it to, once they say which route they have
	private static final int[] NAME_COLORS = { 0xFFFF6B6B, 0xFFFFA94D, 0xFFFFE066, 0xFF8CE99A, 0xFF63E6BE, 0xFF74C0FC, 0xFFB197FC, 0xFFF783AC };
	private static final List<String[]> CHAT = new ArrayList<>();   // the squad's last messages { who, text } (this session)
	private static boolean chatUnread = false;
	private static int chatTotal = 0;   // messages ever added to CHAT
	private static final ArrayDeque<Long> MY_SENDS = new ArrayDeque<>();   // when we sent the last messages,
	private static final Map<String, ArrayDeque<Long>> THEIR_SENDS = new LinkedHashMap<>();   // and when each member did
	private static long cooldownUntil = 0;   // no sending before then
	private static final String MODRINTH_ID = "basescout-route";   // modrinth_id in gradle.properties
	private static boolean updateCheck = true, updateAsked = false;
	private static volatile String newVersion = null;   // found by the update check, said on the next tick
	private record Gone(long at, boolean led) {}
	private static final Map<String, Gone> GONE = new LinkedHashMap<>();   // members who logged off: they're taken back if they ask soon
	private static final long REJOIN_TIME = 30 * 60_000L;
	private static final Set<String> PAST = new LinkedHashSet<>(), REJOIN = new LinkedHashSet<>();   // our last squad (kept in the config), and those asked to take us back
	private static String pastWorld = null;   // the server PAST was on,
	private static long pastAt = 0, pastSaved = 0;   // when we were last in it, and when that was last written
	private static int rejoinIn = 0;   // ticks before asking
	private static boolean keyFixed = false;   // (/route gui) routes sent by the squad shown in the chat; the squad's marks on the Route page
	private static long doneAt = 0;   // when the route was finished: "Route done" shows 5 seconds, then the box hides
	private static final boolean[] SHOW = { true, true, true, true };   // in the box (/route gui): the stop's number, its name, how far, its height

	@Override
	public void onInitializeClient() {
		load();
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(
				ClientCommands.literal("route").executes(c -> help(c.getSource()))
						.then(ClientCommands.literal("paste").executes(c -> paste(c.getSource(), null))
								.then(ClientCommands.argument("code", StringArgumentType.greedyString()).executes(c -> paste(c.getSource(), StringArgumentType.getString(c, "code")))))
						.then(ClientCommands.literal("next").executes(c -> step(c.getSource(), 1)))
						.then(ClientCommands.literal("back").executes(c -> step(c.getSource(), -1)))
						.then(ClientCommands.literal("list").executes(c -> list(c.getSource())))
						.then(ClientCommands.literal("hide").executes(c -> show(c.getSource(), false)))
						.then(ClientCommands.literal("show").executes(c -> show(c.getSource(), true)))
						.then(ClientCommands.literal("edit").executes(c -> {
							pending = new MoveScreen(null);
							return 1;
						}))
						.then(ClientCommands.literal("save").then(ClientCommands.argument("name", StringArgumentType.greedyString())
								.executes(c -> saveAs(c.getSource(), StringArgumentType.getString(c, "name")))))
						.then(ClientCommands.literal("load").executes(c -> savedList(c.getSource()))
								.then(ClientCommands.argument("name", StringArgumentType.greedyString()).suggests((c, b) -> SharedSuggestionProvider.suggest(SAVED.keySet(), b))
										.executes(c -> loadSaved(c.getSource(), StringArgumentType.getString(c, "name")))))
						.then(ClientCommands.literal("delete").then(ClientCommands.argument("name", StringArgumentType.greedyString()).suggests((c, b) -> SharedSuggestionProvider.suggest(SAVED.keySet(), b))
								.executes(c -> deleteSaved(c.getSource(), StringArgumentType.getString(c, "name")))))
						.then(ClientCommands.literal("share").executes(c -> share(c.getSource())))
						.then(ClientCommands.literal("team")   // the chat's [Accept] / [Decline] on an invite
								.then(ClientCommands.literal("accept").then(ClientCommands.argument("name", StringArgumentType.word()).executes(c -> {
									accept(StringArgumentType.getString(c, "name"));
									return 1;
								})))
								.then(ClientCommands.literal("decline").then(ClientCommands.argument("name", StringArgumentType.word()).executes(c -> {
									decline(StringArgumentType.getString(c, "name"));
									return 1;
								})))
								.then(ClientCommands.literal("load").then(ClientCommands.argument("name", StringArgumentType.word()).executes(c -> {
									loadFrom(StringArgumentType.getString(c, "name"));
									return 1;
								}))))
						.then(ClientCommands.literal("gui").executes(c -> {
							pending = new KeysScreen(null);
							return 1;
						}))
						.then(ClientCommands.literal("clear").executes(c -> clear(c.getSource())))));
		keyGui = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.basescout_route.open_gui", InputConstants.Type.KEYBOARD, InputConstants.KEY_F9,
				KeyMapping.Category.register(Identifier.fromNamespaceAndPath("basescout_route", "route"))));
		ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signed, sender, type, time) -> !team(message));   // a friend's mod's /msg: read, and kept out of the chat
		ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> overlay || !team(message));
		ClientReceiveMessageEvents.CHAT.register((message, signed, sender, type, time) -> seen(message));
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (!overlay) seen(message);
		});
		LevelRenderEvents.BEFORE_TRANSLUCENT_TERRAIN.register(BaseScoutRoute::beam);
		ClientTickEvents.END_CLIENT_TICK.register(BaseScoutRoute::tick);
		ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> {
			joined(client);
			checkUpdate();
		});
		ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> {
			clearChat();
			if (SQUAD.isEmpty()) return;
			stamp();
			save();
		});
		HudElementRegistry.attachElementAfter(VanillaHudElements.BOSS_BAR, Identifier.fromNamespaceAndPath("basescout_route", "next_stop"), BaseScoutRoute::hud);
	}

	// ---- commands ----
	private static int help(FabricClientCommandSource src) {
		src.sendFeedback(Component.literal(tr("Base Scout Route: on the site, press Mod in the Route panel, then in the chat Ctrl+V and Enter (a long route: /route paste, then paste it in the window).\n/route next, /route back: skip a stop or go back one · /route list · /route hide, /route show · /route edit: move, resize or recolour the box · /route save <name>, /route load [name], /route delete <name>: routes kept by name · /route share: in the chat, for the others · /route clear\n/route gui: the settings (keys or combos such as Ctrl + Shift + L for next, back and show / hide; Edit the box)")));
		return 1;
	}

	private static int paste(FabricClientCommandSource src, String given) {
		if (given == null) {   // /route paste alone: the window
			pending = new PasteScreen();
			return 1;
		}
		String err = load(given);
		if (err != null) {
			src.sendError(Component.literal(err));
			return 0;
		}
		src.sendFeedback(loaded());
		return 1;
	}

	/** Reads a route code and makes it the route: null when done, else what went wrong. */
	private static String load(String raw) {
		if (!isRoute(raw)) return tr("No route here: on the site, press Mod in the Route panel, then paste it.");
		try {
			Route r = parse(raw);
			routeName = null;
			STOPS.clear();
			STOPS.addAll(r.stops());
			dim = r.dim();
			next = 0;
			shown = true;
			code = code(raw);
			save();
			return null;
		} catch (RuntimeException ex) {
			return tr("This route code could not be read. Type /route paste alone and paste it in the window (Ctrl+V).");
		}
	}

	private static Component loaded() {
		Stop s = STOPS.get(0);
		return Component.literal(tr("Route loaded: ")).withStyle(ChatFormatting.GREEN)
				.append(Component.literal(trf("%d stops in the %s. First: ", STOPS.size(), dimName())).withStyle(ChatFormatting.GRAY))
				.append(Component.literal(tr(s.name())).withStyle(ChatFormatting.YELLOW))
				.append(Component.literal("  " + s.x() + ", " + s.z() + (s.y() != null ? " · Y " + s.y() : "")).withStyle(ChatFormatting.AQUA));
	}

	private static String code(String raw) {   // the code alone, even if the whole command was pasted after /route paste
		String t = raw.trim();
		return t.startsWith("/route paste ") ? t.substring(13).trim() : t;
	}

	private static boolean isRoute(String raw) {
		return raw != null && (code(raw).startsWith("BSR1:") || code(raw).startsWith("B2"));
	}

	private static Route parse(String raw) {
		String t = code(raw);
		List<Stop> list = new ArrayList<>();
		String d;
		if (t.startsWith("BSR1:")) {   // long form: base64 JSON, with the names
			JsonObject o = JsonParser.parseString(new String(Base64.getDecoder().decode(t.substring(5)), StandardCharsets.UTF_8)).getAsJsonObject();
			for (JsonElement e : o.getAsJsonArray("stops")) {
				JsonArray a = e.getAsJsonArray();
				String nm = a.get(2).getAsString();   // the site's name, in its language
				if (a.size() > 4 && !a.get(4).isJsonNull()) nm = NAMES.getOrDefault(a.get(4).getAsString(), nm);   // 5th: the structure's key: the English name, so the tips and the French names work whatever the site's language
				list.add(new Stop(a.get(0).getAsInt(), a.get(1).getAsInt(), nm, a.size() > 3 && !a.get(3).isJsonNull() ? a.get(3).getAsInt() : null));
			}
			int n = o.has("dim") ? o.get("dim").getAsInt() : 0;
			d = n == -1 ? "n" : n == 1 ? "e" : "o";
		} else {   // short form: B2o:x,z,key;x,z;... (base 36, a point of the map has no key)
			d = t.substring(2, 3);
			for (String part : t.substring(t.indexOf(':') + 1).split(";")) {
				if (part.isBlank()) continue;
				String[] f = part.split(",");
				String key = f.length > 2 ? f[2] : "";
				list.add(new Stop(Integer.parseInt(f[0], 36), Integer.parseInt(f[1], 36), NAMES.getOrDefault(key, key.isEmpty() ? "Point" : key),
						f.length > 3 && !f[3].isEmpty() ? Integer.valueOf(Integer.parseInt(f[3], 36)) : null));
			}
		}
		if (list.isEmpty()) throw new IllegalArgumentException("no stops");
		return new Route(d.equals("n") ? "minecraft:the_nether" : d.equals("e") ? "minecraft:the_end" : "minecraft:overworld", list);
	}

	private static int step(FabricClientCommandSource src, int by) {
		if (STOPS.isEmpty()) return none(src);
		next = Math.max(0, Math.min(STOPS.size(), next + by));
		save();
		src.sendFeedback(Component.literal(next < STOPS.size() ? trf("Next stop: %d. %s", next + 1, tr(STOPS.get(next).name())) : tr("Route done.")));
		return 1;
	}

	private static int list(FabricClientCommandSource src) {
		if (STOPS.isEmpty()) return none(src);
		long total = 0;
		for (int i = 1; i < STOPS.size(); i++) total += leg(i);
		MutableComponent m = Component.literal(tr("Route")).withStyle(ChatFormatting.GOLD)
				.append(Component.literal(trf(" · %s · %d stops · %d blocks", dimName(), STOPS.size(), total)).withStyle(ChatFormatting.GRAY));
		Minecraft mc = Minecraft.getInstance();
		for (int i = 0; i < STOPS.size(); i++) {
			Stop s = STOPS.get(i);
			m.append(Component.literal("\n"));
			if (i < next) {   // done
				m.append(Component.literal(" ✔ " + (i + 1) + ". " + tr(s.name()) + "  " + s.x() + ", " + s.z()).withStyle(ChatFormatting.DARK_GRAY));
				continue;
			}
			boolean here = i == next;
			m.append(Component.literal(here ? " ➜ " : "    ").withStyle(ChatFormatting.YELLOW))
					.append(Component.literal((i + 1) + ". ").withStyle(ChatFormatting.GRAY))
					.append(Component.literal(tr(s.name())).withStyle(here ? ChatFormatting.YELLOW : ChatFormatting.WHITE))
					.append(Component.literal("  " + s.x() + ", " + s.z() + (s.y() != null ? " · Y " + s.y() : "")).withStyle(ChatFormatting.AQUA));
			String extra = here && mc.player != null
					? trf("  · %d blocks away", Math.round(Math.hypot(s.x() + 0.5 - mc.player.getX(), s.z() + 0.5 - mc.player.getZ())))
					: i > 0 ? "  +" + leg(i) : "";
			m.append(Component.literal(extra).withStyle(ChatFormatting.GRAY));
		}
		src.sendFeedback(m);
		return 1;
	}

	private static long leg(int i) {   // blocks from the stop before
		Stop a = STOPS.get(i - 1), b = STOPS.get(i);
		return Math.round(Math.hypot(b.x() - a.x(), b.z() - a.z()));
	}

	private static int show(FabricClientCommandSource src, boolean on) {
		shown = on;
		save();
		src.sendFeedback(Component.literal(tr(on ? "Route shown." : "Route hidden (/route show to bring it back).")));
		return 1;
	}

	private static int clear(FabricClientCommandSource src) {
		routeName = null;
		STOPS.clear();
		next = 0;
		code = null;
		save();
		src.sendFeedback(Component.literal(tr("Route cleared.")));
		return 1;
	}

	private static int saveAs(FabricClientCommandSource src, String name) {
		if (STOPS.isEmpty()) return none(src);
		routeName = name.trim();
		SAVED.put(name.trim(), routeJson());
		save();
		src.sendFeedback(Component.literal(trf("Route saved as \"%s\": /route load %s brings it back.", name.trim(), name.trim())).withStyle(ChatFormatting.GREEN));
		return 1;
	}

	private static int loadSaved(FabricClientCommandSource src, String name) {
		JsonObject o = SAVED.get(name.trim());
		if (o == null) {
			src.sendError(Component.literal(trf("No route saved as \"%s\". /route load lists them.", name.trim())));
			return 0;
		}
		readRoute(o);
		routeName = name.trim();
		shown = true;
		save();
		src.sendFeedback(loaded());
		return 1;
	}

	private static int savedList(FabricClientCommandSource src) {
		if (SAVED.isEmpty()) {
			src.sendError(Component.literal(tr("No saved route yet: /route save <name> keeps the route you have.")));
			return 0;
		}
		MutableComponent m = Component.literal(tr("Saved routes (click one to load it):")).withStyle(ChatFormatting.GOLD);
		for (Map.Entry<String, JsonObject> e : SAVED.entrySet()) {
			String d = e.getValue().get("dim").getAsString();
			m.append(Component.literal("\n ➜ ").withStyle(ChatFormatting.GRAY))
					.append(Component.literal(e.getKey()).withStyle(ChatFormatting.YELLOW).withStyle(st -> st.withClickEvent(new ClickEvent.RunCommand("/route load " + e.getKey()))))
					.append(Component.literal(trf("  %d stops · %s", e.getValue().getAsJsonArray("stops").size(), d.endsWith("the_nether") ? tr("Nether") : d.endsWith("the_end") ? tr("End") : tr("Overworld"))).withStyle(ChatFormatting.GRAY));
		}
		src.sendFeedback(m);
		return 1;
	}

	private static int deleteSaved(FabricClientCommandSource src, String name) {
		if (SAVED.remove(name.trim()) == null) {
			src.sendError(Component.literal(trf("No route saved as \"%s\".", name.trim())));
			return 0;
		}
		save();
		src.sendFeedback(Component.literal(trf("Saved route \"%s\" deleted.", name.trim())));
		return 1;
	}

	/** The route in the chat, as the command that loads it: players with the mod get a link to click under it. */
	private static String me() {
		return Minecraft.getInstance().player == null ? "" : Minecraft.getInstance().player.getName().getString();
	}

	/** A message to a friend's mod, by /msg (sent by tick, one every half second). */
	private static void send(String to, String what) {
		if (to.matches("[A-Za-z0-9_]{1,16}")) OUTBOX.add("msg " + to + " BSR! " + what);
	}

	/** In the server's player list. */
	private static boolean online(String name) {
		Minecraft mc = Minecraft.getInstance();
		return mc.getConnection() != null && mc.getConnection().getPlayerInfo(name) != null;
	}

	private static void tell(Minecraft mc, String text) {
		if (mc.player != null) mc.player.sendSystemMessage(Component.literal(text).withStyle(ChatFormatting.AQUA));
	}

	private static void ping(Minecraft mc) {
		mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, 1.0F));
	}

	/** A member's colour, from their name: the same on every screen. */
	private static int colorOf(String name) {
		return NAME_COLORS[Math.floorMod(name.toLowerCase(Locale.ROOT).hashCode(), NAME_COLORS.length)];
	}

	private static boolean blocked(String name) {
		return BLOCKED.stream().anyMatch(name::equalsIgnoreCase);
	}

	static void block(String name) {
		BLOCKED.add(name);
		INVITES.remove(name);
		ROUTES_IN.remove(name);
		save();
	}

	/** Everyone gets the whole squad, and its leader. */
	private static void sendSquad() {
		String list = String.join(",", SQUAD) + "," + me();
		for (String s : SQUAD) send(s, "squad " + me() + " " + list + " " + leader);
	}

	static void invite(String name) {
		if (SQUAD.isEmpty()) leader = me();   // starting a squad: its leader
		rejoinIn = 0;
		REJOIN.clear();
		INVITED.add(name);
		send(name, "invite " + me());
	}

	static void accept(String from) {
		Minecraft mc = Minecraft.getInstance();
		if (!INVITES.remove(from)) {
			tell(mc, trf("No invite from %s now", from));
			return;
		}
		if (SQUAD.isEmpty()) {
			leader = from;   // until the squad's list says who leads
			GONE.clear();
		}
		rejoinIn = 0;
		REJOIN.clear();
		SQUAD.add(from);
		save();
		haveSent = null;
		send(from, "join " + me());
		tell(mc, trf("You joined %s's squad", from));
	}

	static void decline(String from) {
		if (INVITES.remove(from)) send(from, "decline " + me());
	}

	/** The squad chat is forgotten when we leave the squad (or are removed from it) or the server. */
	private static void clearChat() {
		CHAT.clear();
		NOTICES.clear();
		chatTotal++;   // the window wraps it again
		chatUnread = false;
	}

	static void leave() {
		for (String m : SQUAD) send(m, "leave " + me());
		SQUAD.clear();
		leader = null;
		clearChat();
		forget();
		save();
	}

	/** Out of the squad for good: nothing to come back to. */
	private static void forget() {
		GONE.clear();
		PAST.clear();
		REJOIN.clear();
		OWED.clear();
		rejoinIn = 0;
	}

	/** Remembers the squad we're in, to ask for it again after logging off. */
	private static void stamp() {
		if (SQUAD.isEmpty() || world == null) return;
		PAST.clear();
		PAST.addAll(SQUAD);
		pastWorld = world;
		pastAt = System.currentTimeMillis();
	}

	/** Sends a message to everyone in the squad (/route gui > Squad chat). */
	static void say(String text) {
		if (SQUAD.isEmpty() || text.isBlank() || cooldown() > 0) return;
		for (String m : SQUAD) send(m, "say " + me() + " " + text.trim());
		chat(me(), text.trim());
		if (inThreeSeconds(MY_SENDS) >= 3) {   // 3 in a row: wait 5 seconds
			cooldownUntil = System.currentTimeMillis() + 5000;
			MY_SENDS.clear();
		}
	}

	/** Milliseconds before we may send again. */
	private static long cooldown() {
		return Math.max(0, cooldownUntil - System.currentTimeMillis());
	}

	/** Adds a message sent now: how many there were in the last 3 seconds. */
	private static int inThreeSeconds(ArrayDeque<Long> times) {
		long now = System.currentTimeMillis();
		times.add(now);
		while (now - times.peekFirst() > 3000) times.pollFirst();
		return times.size();
	}

	private static void chat(String who, String text) {
		CHAT.add(new String[] { who, text });
		chatTotal++;
		if (CHAT.size() > 100) CHAT.remove(0);
	}

	/** The leader removes someone from the squad (everyone, them included, is told). */
	static void kick(String who) {
		if (!me().equals(leader) || !SQUAD.contains(who)) return;
		for (String m : SQUAD) send(m, "kick " + me() + " " + who);
		SQUAD.remove(who);
		HAVE.remove(who);
		LAST.remove(who);
		save();
	}

	/** After the leader left: the first name (A to Z) of those left leads, the same for everyone. */
	private static void newLeader() {
		List<String> all = new ArrayList<>(SQUAD);
		all.add(me());
		all.sort(String.CASE_INSENSITIVE_ORDER);
		leader = SQUAD.isEmpty() ? null : all.get(0);
	}

	/** A team message (a friend's mod's /msg, or the server's copy of ours): handled; true hides it from the chat. */
	private static boolean team(Component message) {
		String t = message.getString();
		int at = t.indexOf("BSR! ");
		if (at < 0) return false;
		Minecraft mc = Minecraft.getInstance();
		Matcher m = TEAM.matcher(t.substring(at));
		if (!m.find() || mc.player == null) return true;
		String what = m.group(1), from = m.group(2);
		String rest = m.group(3) == null ? "" : m.group(3).trim();
		if (from.equalsIgnoreCase(me())) return true;   // what we sent, shown back by the server
		if (blocked(from) && (what.equals("invite") || what.equals("route") || what.equals("say"))) return true;
		switch (what) {
			case "invite" -> {
				INVITES.add(from);
				mc.player.sendSystemMessage(Component.literal("✉ " + trf("%s invites you to their squad  ", from)).withStyle(ChatFormatting.AQUA)
						.append(Component.literal(tr("[Accept]")).withStyle(ChatFormatting.GREEN).withStyle(st -> st.withClickEvent(new ClickEvent.RunCommand("/route team accept " + from))))
						.append(Component.literal(" "))
						.append(Component.literal(tr("[Decline]")).withStyle(ChatFormatting.RED).withStyle(st -> st.withClickEvent(new ClickEvent.RunCommand("/route team decline " + from)))));
				ping(mc);
			}
			case "say" -> {
				if (SQUAD.contains(from) && !rest.isEmpty() && inThreeSeconds(THEIR_SENDS.computeIfAbsent(from, k2 -> new ArrayDeque<>())) <= 3) {   // no flood
					chat(from, rest);
					if (notice) {
						NOTICES.add(new Notice(from, rest, System.currentTimeMillis()));
						while (NOTICES.size() > 3) NOTICES.remove(0);
					}
					chatUnread = true;
					if (msgSound) ping(mc);
				}
			}
			case "rejoin" -> {   // back after logging off: only someone who was in the squad
				Gone g = GONE.remove(from);
				boolean recent = g != null && System.currentTimeMillis() - g.at() < REJOIN_TIME;
				if (!blocked(from) && (recent || SQUAD.contains(from))) {
					if (leader == null) leader = recent && g.led() ? from : me();   // else the leader now stays
					SQUAD.add(from);
					HAVE.remove(from);
					haveSent = null;
					if (me().equals(leader)) OWED.add(from);
					save();
					sendSquad();
					tell(mc, trf("%s is back in your squad", from));
				}
			}
			case "join" -> {
				if (INVITED.remove(from)) {
					SQUAD.add(from);
					save();
					tell(mc, trf("%s joined your squad", from));
					haveSent = null;   // the newcomer learns which route we have
					if (leader == null) leader = me();
					sendSquad();
					if (me().equals(leader)) OWED.add(from);
				}
			}
			case "decline" -> {
				if (INVITED.remove(from)) tell(mc, trf("%s declined your invite", from));
			}
			case "squad" -> {
				if (SQUAD.contains(from) || REJOIN.contains(from)) {   // REJOIN: they take us back
					if (REJOIN.contains(from) && SQUAD.add(from)) tell(mc, trf("You're back in %s's squad", from));
					String[] w = rest.split(" ");
					List<String> added = new ArrayList<>();
					for (String s : w[0].split(",")) if (s.matches("[A-Za-z0-9_]{1,16}") && !s.equalsIgnoreCase(me()) && SQUAD.add(s)) {
						GONE.remove(s);
						if (!REJOIN.contains(s)) added.add(s);   // really new, not there before we left
					}
					if (w.length > 1 && w[1].matches("[A-Za-z0-9_]{1,16}")) leader = w[1];
					if (me().equals(leader)) OWED.addAll(added);
					save();
					haveSent = null;
				}
			}
			case "leave" -> {
				GONE.remove(from);
				if (SQUAD.remove(from)) {
					if (from.equals(leader)) newLeader();
					save();
					tell(mc, trf("%s left your squad", from) + (me().equals(leader) && !SQUAD.isEmpty() ? tr(": you lead it now") : ""));
				}
			}
			case "kick" -> {   // "who": only from the leader
				if (from.equals(leader) && SQUAD.contains(from)) {
					if (rest.equalsIgnoreCase(me())) {
						SQUAD.clear();
						leader = null;
						clearChat();
						forget();
						tell(mc, trf("%s removed you from the squad", from));
					} else if (SQUAD.remove(rest)) tell(mc, trf("%s removed %s from the squad", from, rest));
					save();
				}
			}
			case "route" -> {   // a squad member's route ("code name"): Load it on the Team page (a sound, and ✉ on the Team tab), not in the chat
				String[] w = rest.split(" ", 2);
				String code = w[0], rname = w.length > 1 ? w[1].trim() : "";
				if ((SQUAD.contains(from) || FRIENDS.stream().anyMatch(from::equalsIgnoreCase)) && squadRoutes && SHARED.matcher("/route paste " + code).matches()) {
					ROUTES_IN.put(from, new String[] { code, rname });
					ping(mc);
				}
			}
			case "have" -> {
				if (SQUAD.contains(from)) {
					HAVE.put(from, rest);
					if (OWED.remove(from) && autoShare && me().equals(leader) && !STOPS.isEmpty() && sendRoute(from) < 0) tell(mc, tr("Auto-share: this route is too long for /msg"));
				}
			}
			default -> {   // reached: "x z name (n/total)"
				if (SQUAD.contains(from)) {
					String[] w = rest.split(" ", 3);
					if (w.length == 3 && w[0].matches("-?\\d+") && w[1].matches("-?\\d+")) {
						// under our route when the stop is on it, else under theirs (to show once we load it)
						boolean ours = STOPS.stream().anyMatch(s -> (s.x() + " " + s.z()).equals(w[0] + " " + w[1]));
						String route = ours ? myHave() : HAVE.get(from);
						if (route != null) {
							SQUAD_DONE.computeIfAbsent(route, k2 -> new LinkedHashMap<>()).computeIfAbsent(from, k2 -> new LinkedHashSet<>()).add(w[0] + "," + w[1]);
							save();
						}
						rest = w[2];
					}
					LAST.put(from, rest);
					tell(mc, trf("★ %s reached %s", from, rest));
					ping(mc);
				}
			}
		}
		return true;
	}

	private static int share(FabricClientCommandSource src) {
		if (STOPS.isEmpty()) return none(src);
		int n = shareTo(routeJson(), routeName, null);
		if (n < 0) {
			src.sendError(Component.literal(shareError(n)));
			return 0;
		}
		src.sendFeedback(Component.literal(trf(n == 1 ? "Sent to %d member" : "Sent to %d members", n)));
		return 1;
	}

	private static String shareError(int n) {
		return n == -2 ? tr("No squad now: invite a friend on the Team page.") : tr("This route is too long for /msg");
	}

	/** Sends a route (the route now, or a saved one) with its name, by /msg, to everyone in the squad or to one member (only): how many, -1 too long for /msg, -2 nobody to send to. Nothing goes in the public chat. */
	private static int shareTo(JsonObject r, String nm, String only) {
		List<String> to = new ArrayList<>(), what = new ArrayList<>();
		for (String m : SQUAD) if (only == null || m.equals(only)) to.add(m);
		if (only != null && to.isEmpty()) to.add(only);   // one friend, not in the squad
		if (to.isEmpty()) return -2;
		String c = "route " + me() + " " + routeCode(r), with = nm == null ? "" : " " + nm;
		for (String m : to) {
			String w = ("msg " + m + " BSR! " + c + with).length() <= 256 ? c + with : c;   // the name, when it fits
			if (("msg " + m + " BSR! " + w).length() > 256) return -1;
			what.add(w);
		}
		for (int i = 0; i < to.size(); i++) send(to.get(i), what.get(i));
		return to.size();
	}

	/** A kept route's code (one made again from its stops for a route kept from before 1.9.0). */
	private static String routeCode(JsonObject r) {
		String c = r.has("code") ? r.get("code").getAsString() : null;
		if (c == null) {   // a route kept from before 1.9.0: its code, made again from the stops
			String d = r.get("dim").getAsString();
			JsonObject o = new JsonObject();
			o.addProperty("dim", d.endsWith("the_nether") ? -1 : d.endsWith("the_end") ? 1 : 0);
			o.add("stops", r.getAsJsonArray("stops"));
			c = "BSR1:" + Base64.getEncoder().encodeToString(o.toString().getBytes(StandardCharsets.UTF_8));
		}
		return c;
	}

	/** Our route's hash (to know who in the squad already has it), "-" for none. */
	private static String myHave() {
		return STOPS.isEmpty() ? "-" : Integer.toHexString(routeCode(routeJson()).hashCode());
	}

	/** Sends the route now (with its name) to the squad members who don't have it: how many got it, -1 when too long for /msg. */
	static int routeToSquad() {
		int sent = 0;
		for (String m : SQUAD) {
			int n = sendRoute(m);
			if (n < 0) return -1;
			sent += n;
		}
		return sent;
	}

	/** Sends the route to one member: 1 sent, 0 they have it, -1 too long for /msg. */
	private static int sendRoute(String to) {
		if (myHave().equals(HAVE.get(to))) return 0;
		String what = "route " + me() + " " + routeCode(routeJson()), with = routeName == null ? "" : " " + routeName;
		if (("msg " + to + " BSR! " + what + with).length() <= 256) what += with;   // the name, when it fits
		if (("msg " + to + " BSR! " + what).length() > 256) return -1;
		send(to, what);
		return 1;
	}

	/** Loads a route a squad member sent (with its name). */
	static void loadFrom(String from) {
		Minecraft mc = Minecraft.getInstance();
		String[] r = ROUTES_IN.get(from);
		if (r == null) {
			tell(mc, trf("No route from %s now", from));
			return;
		}
		String err = load(r[0]);
		if (err != null) {
			tell(mc, err);
			return;
		}
		routeName = r[1].isEmpty() ? null : r[1];
		save();
		ROUTES_IN.remove(from);
		tell(mc, trf("Loaded %s's route", from) + (routeName == null ? "" : " \"" + routeName + "\""));
	}

	/** Every key pressed or let go in game (mixin/KeyboardHandlerMixin): true when it was one of the route's keys (the game then ignores it). */
	public static boolean onKey(int action, KeyEvent event) {
		Minecraft mc = Minecraft.getInstance();
		if (action == InputConstants.RELEASE) {
			if (event.key() == held) held = -1;
			return false;
		}
		if (event.key() == held) return false;   // held down: the repeats
		held = event.key();
		if (mc.gui.screen() != null || mc.player == null) return false;   // typing in the chat or a window
		for (int i = 0; i < COMBOS.length; i++) {
			Combo c = COMBOS[i];
			if (c == null || c.key() != event.key() || c.ctrl() != event.hasControlDown() || c.shift() != event.hasShiftDown() || c.alt() != event.hasAltDown()) continue;
			KeysScreen.act(i);
			return true;
		}
		return false;
	}

	/** The server (its address) or the world (its name) being played, or null. */
	private static String worldKey(Minecraft mc) {
		if (mc.getCurrentServer() != null) return "server:" + mc.getCurrentServer().ip.toLowerCase(Locale.ROOT);
		if (mc.getSingleplayerServer() != null) return "world:" + mc.getSingleplayerServer().getWorldData().getLevelName();
		return null;
	}

	/** Joining a server or world: its own route comes back (none if it never had one; the very first one keeps the route there was). */
	private static void joined(Minecraft mc) {
		OUTBOX.clear();   // messages for the last server stay there
		INVITED.clear();
		INVITES.clear();
		String k = worldKey(mc);
		SQUAD.clear();   // the others dropped us when we left: ask them to take us back (below)
		leader = null;
		HAVE.clear();
		LAST.clear();
		GONE.clear();
		REJOIN.clear();
		OWED.clear();
		rejoinIn = k != null && k.equals(pastWorld) && System.currentTimeMillis() - pastAt < REJOIN_TIME ? 100 : 0;   // in 5 seconds, once the player list is there
		if (k == null || k.equals(world)) return;
		JsonObject o = WORLDS.get(k);
		if (o != null) readRoute(o);
		else if (!WORLDS.isEmpty()) {
			STOPS.clear();
			next = 0;
			code = null;
		}
		world = k;
		save();
	}

	/** A chat message with a route in it: a link to load it goes under it (on the next tick, once the message is shown). */
	private static void seen(Component message) {
		Matcher m = SHARED.matcher(message.getString());
		if (m.find() && !m.group(1).equals(code)) INCOMING.add(m.group(1));
	}

	private static int none(FabricClientCommandSource src) {
		src.sendError(Component.literal(tr("No route yet: on the site, press Mod in the Route panel, then in the chat Ctrl+V and Enter.")));
		return 0;
	}

	// ---- update check: asks Modrinth, once per game session, for a newer version (nothing else is sent) ----
	private static String modVersion(String id) {
		return FabricLoader.getInstance().getModContainer(id).map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");
	}

	private static void checkUpdate() {
		if (!updateCheck || updateAsked) return;
		updateAsked = true;
		try {
			String mine = modVersion("basescout_route"), game = modVersion("minecraft");
			URI url = URI.create("https://api.modrinth.com/v2/project/" + MODRINTH_ID + "/version?include_changelog=false&loaders="
					+ URLEncoder.encode("[\"fabric\"]", StandardCharsets.UTF_8) + "&game_versions=" + URLEncoder.encode("[\"" + game + "\"]", StandardCharsets.UTF_8));
			HttpRequest ask = HttpRequest.newBuilder(url).header("User-Agent", "ddehaas78/BaseScout-Route/" + mine).timeout(Duration.ofSeconds(5)).build();
			HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build().sendAsync(ask, HttpResponse.BodyHandlers.ofString()).thenAccept(answer -> {
				if (answer.statusCode() != 200) return;
				String best = mine;
				for (JsonElement e : JsonParser.parseString(answer.body()).getAsJsonArray()) {
					JsonObject v = e.getAsJsonObject();
					String n = v.get("version_number").getAsString();
					if (v.get("version_type").getAsString().equals("release") && newer(n, best)) best = n;
				}
				if (!best.equals(mine)) newVersion = best;
			});   // no network, a slow or odd answer: nothing is said
		} catch (RuntimeException ex) {
			LOG.debug("Update check failed", ex);
		}
	}

	/** Whether version a (x.y.z) is after b. */
	private static boolean newer(String a, String b) {
		String form = "\\d{1,9}(\\.\\d{1,9})*";
		if (!a.matches(form) || !b.matches(form)) return false;
		String[] x = a.split("\\."), y = b.split("\\.");
		for (int i = 0; i < Math.max(x.length, y.length); i++) {
			int p = i < x.length ? Integer.parseInt(x[i]) : 0, q = i < y.length ? Integer.parseInt(y[i]) : 0;
			if (p != q) return p > q;
		}
		return false;
	}

	// ---- in game ----
	private static boolean inDim(Minecraft mc) {
		return mc.level.dimension().identifier().toString().equals(dim);
	}

	/** An Overworld route while in the Nether: 1/8; a Nether route while in the Overworld: 8; otherwise 0 (no matching spot). */
	private static double otherScale(Minecraft mc) {
		String here = mc.level.dimension().identifier().toString();
		if (dim.equals("minecraft:overworld") && here.equals("minecraft:the_nether")) return 1 / 8.0;
		if (dim.equals("minecraft:the_nether") && here.equals("minecraft:overworld")) return 8;
		return 0;
	}

	private static String dimName() {
		return dim.endsWith("the_nether") ? tr("Nether") : dim.endsWith("the_end") ? tr("End") : tr("Overworld");
	}

	/** Reaching the stop moves on to the next one. */
	private static void tick(Minecraft mc) {
		if (pending != null) {
			mc.gui.setScreen(pending);
			pending = null;
		}
		if (newVersion != null && mc.player != null) {
			mc.player.sendSystemMessage(Component.literal(trf("Base Scout Route %s is out (you have %s)  ", newVersion, modVersion("basescout_route"))).withStyle(ChatFormatting.GREEN)
					.append(Component.literal("[Modrinth]").withStyle(ChatFormatting.AQUA)
							.withStyle(st -> st.withClickEvent(new ClickEvent.OpenUrl(URI.create("https://modrinth.com/mod/" + MODRINTH_ID))))));
			newVersion = null;
		}
		while (keyGui.consumeClick()) if (mc.gui.screen() == null) mc.gui.setScreen(new KeysScreen(null));
		if (!keyFixed) {   // 1.23.0 gave F9 as 298, a key this Minecraft doesn't know: F9 for real
			keyFixed = true;
			if (KeyMappingHelper.getBoundKeyOf(keyGui).getValue() == 298 && InputConstants.KEY_F9 != 298) KeysScreen.guiKey(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_F9));
		}
		if (rejoinIn > 0 && mc.player != null && --rejoinIn == 0) for (String m : PAST) if (!blocked(m)) {
			REJOIN.add(m);
			send(m, "rejoin " + me());
		}
		if (!SQUAD.isEmpty() && mc.player != null && --haveWait <= 0) {   // tell the squad which route we have, when it changes
			haveWait = 40;
			for (String m : new ArrayList<>(SQUAD)) if (!online(m)) {   // logged off (not in the player list): out of the squad
				SQUAD.remove(m);
				HAVE.remove(m);
				LAST.remove(m);
				GONE.put(m, new Gone(System.currentTimeMillis(), m.equals(leader)));
				if (m.equals(leader)) newLeader();
				save();
				tell(mc, trf("%s left your squad (offline)", m) + (me().equals(leader) && !SQUAD.isEmpty() ? tr(": you lead it now") : ""));
			}
			if (SQUAD.isEmpty()) leader = null;
			stamp();
			if (!SQUAD.isEmpty() && System.currentTimeMillis() - pastSaved > 30_000) {   // in case the game stops without a disconnect
				pastSaved = System.currentTimeMillis();
				save();
			}
			String h = myHave();
			if (!h.equals(haveSent)) {
				haveSent = h;
				for (String m : SQUAD) send(m, "have " + me() + " " + h);
			}
		}
		if (outWait > 0) outWait--;
		else if (!OUTBOX.isEmpty() && mc.getConnection() != null) {
			String c = OUTBOX.poll();
			if (online(c.split(" ")[1])) {   // "msg name …": not to someone gone (the server would answer "No player was found")
				mc.getConnection().sendCommand(c);
				outWait = 10;
			}
		}
		while (!INCOMING.isEmpty() && mc.player != null) {
			String c = INCOMING.remove(0);
			mc.player.sendSystemMessage(Component.literal(tr("[Base Scout Route: click to load this route]")).withStyle(ChatFormatting.GREEN)
					.withStyle(st -> st.withClickEvent(new ClickEvent.RunCommand("/route paste " + c))));
		}
		if (!shown || mc.player == null || mc.level == null || next >= STOPS.size() || !inDim(mc)) return;
		Stop s = STOPS.get(next);
		double px = mc.player.getX(), pz = mc.player.getZ(), dx = s.x() + 0.5 - px, dz = s.z() + 0.5 - pz, d = Math.hypot(dx, dz);
		if (d < arrive && (s.y() == null || Math.abs(mc.player.getY() - s.y()) < arrive)) {   // a deep stop: that close in height too
			next++;
			if (next >= STOPS.size()) doneAt = System.currentTimeMillis();
			save();
			for (String m : SQUAD) send(m, "reached " + me() + " " + s.x() + " " + s.z() + " " + s.name() + " (" + next + "/" + STOPS.size() + ")");
			if (ding) mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BELL, 1.0F));
			MutableComponent msg = Component.literal(tr("✔ Reached ")).withStyle(ChatFormatting.GREEN).append(Component.literal(tr(s.name())).withStyle(ChatFormatting.WHITE));
			mc.player.sendSystemMessage(next < STOPS.size()
					? msg.append(Component.literal(tr(". Next: ")).withStyle(ChatFormatting.GRAY)).append(Component.literal(tr(STOPS.get(next).name())).withStyle(ChatFormatting.YELLOW))
					: msg.append(Component.literal(tr(". Route done!")).withStyle(ChatFormatting.GOLD)));
			return;
		}
		if (closeAlert && s != closeSaid && d <= mc.options.getEffectiveRenderDistance() * 16) {   // it just came into the render distance
			closeSaid = s;
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_CHIME, 1.0F));
			mc.player.sendSystemMessage(Component.literal(tr("➜ Close: ")).withStyle(ChatFormatting.AQUA).append(Component.literal(tr(s.name())).withStyle(ChatFormatting.WHITE))
					.append(Component.literal(tr(mark == 0 ? ", look for the beam" : mark == 1 ? ", look for the square" : "")).withStyle(ChatFormatting.GRAY)));
		}
	}

	/** Top of the screen (or where /route edit put it): the game's arrow turned towards the stop (as you face), its number, name and distance. */
	private static void hud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Screen open = Minecraft.getInstance().gui.screen();
		if (!(open instanceof MoveScreen) && !(open instanceof KeysScreen)) {   // while /route edit or /route gui is open, its window draws the box and the cards (sharp, above its shade)
			box(graphics, false);
			notices(graphics, false);
		}
	}

	private static void box(GuiGraphicsExtractor graphics, boolean edit) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) return;
		boolean live = shown && !STOPS.isEmpty();
		if (!live && !edit) return;
		String text;
		double rel = Double.NaN;   // degrees to turn, positive: to the right
		if (!live) {   // /route edit without a route: an example to place
			text = line(1, 3, "Village", -51, null, 250);
			rel = 0;
		} else if (next >= STOPS.size()) {
			if (System.currentTimeMillis() - doneAt > 5000) return;   // done a while ago: no box
			text = trf("Route done (%d stops)", STOPS.size());
		} else if (!inDim(mc) && otherScale(mc) == 0) {
			text = trf("Route: go to the %s", dimName());
		} else {
			Stop s = STOPS.get(next);
			double f = inDim(mc) ? 1 : otherScale(mc);   // Overworld route in the Nether: the same spot there (÷ 8), and the other way round (× 8)
			int tx = (int) Math.floor(s.x() * f), tz = (int) Math.floor(s.z() * f);
			double dx = tx + 0.5 - mc.player.getX(), dz = tz + 0.5 - mc.player.getZ();
			rel = Math.toDegrees(Math.atan2(-dx, dz)) - mc.player.getYRot();   // Minecraft's yaw: 0 = south, 90 = west
			rel = ((rel % 360) + 540) % 360 - 180;
			double dy = f == 1 && s.y() != null ? s.y() - mc.player.getY() : 0;   // a deep stop: the height counts in the distance too
			text = line(next + 1, STOPS.size(), s.name(), f == 1 ? s.y() : null, f == 1 ? null : (f < 1 ? tr("Nether") : tr("Overworld")) + " " + tx + " " + tz, Math.round(Math.sqrt(dx * dx + dz * dz + dy * dy)));
			if (netherTip && f == 1 && dim.endsWith("overworld") && Math.hypot(dx, dz) > 1000) text += " · " + tr("via the Nether") + " " + Math.round(Math.hypot(dx, dz) / 8);   // far: the Nether's way is 8 times shorter
		}
		boolean nav = !Double.isNaN(rel);
		int ptr = pointer == 1 && !compassOk(mc) ? 2 : pointer;   // no compass pictures: the point instead
		int isz = ptr == 1 ? 20 : ptr == 2 ? 14 : 16;   // the pointer's size at size 1
		int icon = nav ? isz + 1 + mc.font.width("  ") : 0, gw = graphics.guiWidth(), gh = graphics.guiHeight();
		int pad = BOX_PAD[boxStyle], ox = pad + (boxStyle == 3 ? 4 : 0);   // the colour bar takes 4 more on the left
		baseW = mc.font.width(text) + icon + 4 + 2 * pad + (boxStyle == 3 ? 4 : 0);   // the box at size 1, tight around the pointer and the text
		baseH = (nav ? isz + 2 : 12) + 2 * pad;   // (the gap after the pointer is two spaces wide, like the one after the number)
		int bw = Math.round(baseW * hudScale), bh = Math.round(baseH * hudScale);
		int left = hudX < 0 ? (gw - bw) / 2 : Math.round(hudX * gw - bw / 2f), top = hudX < 0 ? (nav ? 2 : 1) : Math.round(hudY * gh);
		left = Math.max(0, Math.min(gw - bw, left));   // always whole on the screen
		top = Math.max(0, Math.min(gh - bh, top));
		boxL = left;
		boxT = top;
		boxW = bw;
		boxH = bh;
		int col = 0xFF000000 | hudColor, tcol = col;
		boolean shadow = true;
		if (boxStyle == 0) graphics.fill(left, top, left + bw, top + bh, hudBg << 24);
		graphics.pose().pushMatrix();
		graphics.pose().translate(left, top);
		graphics.pose().scale(hudScale);
		if (boxStyle == 1) {   // tooltip
			graphics.fill(0, 0, baseW, baseH, 0xFF100010);
			frame(graphics, 1, 1, baseW - 1, baseH - 1, 0xFF5000FF);
			frame(graphics, 2, 2, baseW - 2, baseH - 2, 0xFF28007F);
		} else if (boxStyle == 2) {   // clear dark
			graphics.fill(0, 0, baseW, baseH, 0xB8000000);
			frame(graphics, 0, 0, baseW, baseH, 0xFFFFFFFF);
		} else if (boxStyle == 3) {   // colour bar, in the text's colour
			graphics.fill(0, 0, baseW, baseH, 0xFF141416);
			frame(graphics, 0, 0, baseW, baseH, 0xFF46464A);
			graphics.fill(0, 0, 4, baseH, col);
		} else if (boxStyle == 4) {   // parchment
			slice(graphics, MAP_PAPER, 64, 64, 6, baseW, baseH, 0xFFD6BE96);
			tcol = 0xFF463018;
			shadow = false;
		} else if (boxStyle == 5) {   // recipe toast
			slice(graphics, TOAST_LIGHT, 160, 32, 3, baseW, baseH, 0xFFDEDEDE);
			tcol = 0xFF282828;
			shadow = false;
		} else if (boxStyle == 6) {   // terminal
			graphics.fill(0, 0, baseW, baseH, 0xFF040A04);
			frame(graphics, 0, 0, baseW, baseH, 0xFF28A03C);
			tcol = 0xFF46E664;
			col = tcol;
		}
		if (nav) {
			int pcx = ox + 1 + isz / 2, pcy = baseH / 2;
			pointerAt(graphics, ptr, pcx, pcy, isz, (float) Math.toRadians(rel), col);
			graphics.text(mc.font, text, ox + icon, (baseH - 8) / 2, tcol, shadow);
		} else {
			graphics.text(mc.font, text, ox + 2, (baseH - 8) / 2, tcol, shadow);
		}
		graphics.pose().popMatrix();
		if (edit) {   // a frame in the text's colour, and a small white square on each corner: drag one to resize the box
			graphics.fill(left - 1, top - 1, left + bw + 1, top, col);
			graphics.fill(left - 1, top + bh, left + bw + 1, top + bh + 1, col);
			graphics.fill(left - 1, top, left, top + bh, col);
			graphics.fill(left + bw, top, left + bw + 1, top + bh, col);
			for (int cx : new int[] { left, left + bw }) for (int cy : new int[] { top, top + bh }) {
				graphics.fill(cx - 3, cy - 3, cx + 3, cy + 3, 0xFF000000);
				graphics.fill(cx - 2, cy - 2, cx + 2, cy + 2, 0xFFFFFFFF);
			}
			int mx = left + bw / 2;   // and a wider one in the middle of the top and of the bottom: resizes it around its middle
			for (int cy : new int[] { top, top + bh }) {
				graphics.fill(mx - 6, cy - 3, mx + 6, cy + 3, 0xFF000000);
				graphics.fill(mx - 5, cy - 2, mx + 5, cy + 2, 0xFFFFFFFF);
			}
		}
	}

	/** The box's text, with what /route gui shows: "1/3  Village · Y -51 · 250 blocks" (other: the same spot in the other dimension, always shown). */
	private static String line(int n, int total, String name, Integer y, String other, long dist) {
		List<String> parts = new ArrayList<>();
		if (SHOW[1]) parts.add(tr(name));
		if (other != null) parts.add(other);
		if (SHOW[3] && y != null) parts.add("Y " + y);
		if (SHOW[2]) parts.add(dist + " " + tr("blocks"));
		return (SHOW[0] ? n + "/" + total + (parts.isEmpty() ? "" : "  ") : "") + String.join(" · ", parts);
	}

	/** The next stop's mark, in the box's colour, once its ground is loaded (within the render distance): a beacon's beam
	 *  where it is (wider far away, to stay visible), or a square on the ground above it. */
	private static void beam(LevelRenderContext context) {
		Minecraft mc = Minecraft.getInstance();
		if (!shown || mark == 2 || mc.player == null || mc.level == null || next >= STOPS.size()) return;
		double f = inDim(mc) ? 1 : otherScale(mc);
		if (f == 0) return;
		Stop s = STOPS.get(next);
		Vec3 cam = context.levelState().cameraRenderState.pos;
		int bx = (int) Math.floor(s.x() * f), bz = (int) Math.floor(s.z() * f);
		double dx = bx + 0.5 - cam.x, dz = bz + 0.5 - cam.z, d = Math.hypot(dx, dz);
		if (d > mc.options.getEffectiveRenderDistance() * 16 || !mc.level.hasChunk(bx >> 4, bz >> 4)) return;   // only within the render distance
		if (mark == 1) {
			float h = (float) Math.max(0.5, d / 120), e = h / 8, x0 = (float) dx - h, x1 = (float) dx + h, z0 = (float) dz - h, z1 = (float) dz + h;
			float y = (float) (mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) + 0.02 - cam.y);
			int fill = 0x50000000 | hudColor, edge = 0xC0000000 | hudColor;
			context.submitNodeCollector().submitCustomGeometry(context.poseStack(), squareType(), (pose, v) -> {
				flat(pose, v, x0, z0, x1, z1, y, fill);
				flat(pose, v, x0, z0, x1, z0 + e, y, edge);   // its edges, brighter
				flat(pose, v, x0, z1 - e, x1, z1, y, edge);
				flat(pose, v, x0, z0 + e, x0 + e, z1 - e, y, edge);
				flat(pose, v, x1 - e, z0 + e, x1, z1 - e, y, edge);
			});
			return;
		}
		if (d < 2) return;   // standing in it
		float r = (float) Math.max(0.25, d / 400);   // a beacon's own glow up close
		PoseStack ps = context.poseStack();
		ps.pushPose();
		ps.translate(dx - 0.5, -64 - cam.y, dz - 0.5);   // the beam centres itself on the block
		BeaconRenderer.submitBeaconBeam(ps, context.submitNodeCollector(), beamTexture(), 1.0F, (System.currentTimeMillis() % 2000) / 50F, 0, 384, 0xFF000000 | hudColor, r * 0.8F, r);
		ps.popPose();
	}

	/** A flat square facing up (x0 < x1, z0 < z1), at height y. */
	private static void flat(PoseStack.Pose pose, VertexConsumer v, float x0, float z0, float x1, float z1, float y, int col) {
		v.addVertex(pose, x0, y, z0).setColor(col);
		v.addVertex(pose, x0, y, z1).setColor(col);
		v.addVertex(pose, x1, y, z1).setColor(col);
		v.addVertex(pose, x1, y, z0).setColor(col);
	}

	private static Identifier beamTex;
	private static RenderType square;

	/** The beacon's beam texture (the game's own). */
	private static Identifier beamTexture() {
		if (beamTex == null) try {
			beamTex = (Identifier) BeaconRenderer.class.getField("BEAM_LOCATION").get(null);
		} catch (ReflectiveOperationException | ClassCastException ex) {
			beamTex = Identifier.withDefaultNamespace("textures/entity/beacon_beam.png");
		}
		return beamTex;
	}

	/** The square's look: the lightning's (shaders draw it), else the debug box's. */
	private static RenderType squareType() {
		if (square == null) try {
			square = (RenderType) RenderTypes.class.getMethod("lightning").invoke(null);
		} catch (ReflectiveOperationException | ClassCastException ex) {
			square = RenderTypes.debugFilledBox();
		}
		return square;
	}

	private static final Identifier LOGO = Identifier.fromNamespaceAndPath("basescout_route", "textures/gui/logo_bw.png");   // the mod's picture in black and white, 16 x 16

	private static double clampD(double v, double lo, double hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	/** A message cut into lines no wider than width; more than max lines: the last one ends with "...". */
	private static List<String> wrapNotice(net.minecraft.client.gui.Font font, String text, int width, int max) {
		List<String> out = new ArrayList<>();
		String cur = "";
		for (String w : text.split(" ")) {
			while (font.width(w) > width) {   // a word wider than a line is cut
				int n = 1;
				while (n < w.length() && font.width(w.substring(0, n + 1)) <= width) n++;
				if (!cur.isEmpty()) {
					out.add(cur);
					cur = "";
				}
				out.add(w.substring(0, n));
				w = w.substring(n);
			}
			String t = cur.isEmpty() ? w : cur + " " + w;
			if (font.width(t) <= width) cur = t;
			else {
				out.add(cur);
				cur = w;
			}
		}
		if (!cur.isEmpty()) out.add(cur);
		if (out.size() > max) {
			out = new ArrayList<>(out.subList(0, max));
			String l = out.get(max - 1);
			while (!l.isEmpty() && font.width(l + "...") > width) l = l.substring(0, l.length() - 1);
			out.set(max - 1, l + "...");
		}
		return out;
	}

	private static void frame(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int col) {   // a 1 pixel frame
		g.fill(x0, y0, x1, y0 + 1, col);
		g.fill(x0, y1 - 1, x1, y1, col);
		g.fill(x0, y0, x0 + 1, y1, col);
		g.fill(x1 - 1, y0, x1, y1, col);
	}

	/** One card (squad message): the mod's picture, the player's name in their colour, the text. h is its height at size 1. */
	private static final Identifier MAP_PAPER = Identifier.withDefaultNamespace("textures/map/map_background.png");   // the game's own pictures, drawn from the game (none is copied here)
	private static final Identifier TOAST_LIGHT = Identifier.withDefaultNamespace("textures/gui/sprites/toast/recipe.png");

	/** A picture used as a frame of any size: its corners and its edges (b pixels, repeated) around a flat colour. */
	private static void slice(GuiGraphicsExtractor g, Identifier tex, int tw, int th, int b, int w, int h, int mid) {
		g.fill(b, b, w - b, h - b, mid);
		g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, 0, 0.0F, 0.0F, b, b, tw, th);
		g.blit(RenderPipelines.GUI_TEXTURED, tex, w - b, 0, (float) (tw - b), 0.0F, b, b, tw, th);
		g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, h - b, 0.0F, (float) (th - b), b, b, tw, th);
		g.blit(RenderPipelines.GUI_TEXTURED, tex, w - b, h - b, (float) (tw - b), (float) (th - b), b, b, tw, th);
		int sx = tw - 2 * b, sy = th - 2 * b;
		for (int x = b; x < w - b; x += sx) {
			int sw = Math.min(sx, w - b - x);
			g.blit(RenderPipelines.GUI_TEXTURED, tex, x, 0, (float) b, 0.0F, sw, b, tw, th);
			g.blit(RenderPipelines.GUI_TEXTURED, tex, x, h - b, (float) b, (float) (th - b), sw, b, tw, th);
		}
		for (int y = b; y < h - b; y += sy) {
			int sh = Math.min(sy, h - b - y);
			g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, y, 0.0F, (float) b, b, sh, tw, th);
			g.blit(RenderPipelines.GUI_TEXTURED, tex, w - b, y, (float) (tw - b), (float) b, b, sh, tw, th);
		}
	}

	private static int darker(int c, float f) {
		return 0xFF000000 | (int) ((c >> 16 & 255) * f) << 16 | (int) ((c >> 8 & 255) * f) << 8 | (int) ((c & 255) * f);
	}

	/** One card (squad message): the mod's picture, the player's name in their colour, the text. h is its height at size 1. noticeStyle picks how it looks. */
	private static void card(GuiGraphicsExtractor g, int left, int top, int h, String who, List<String> lines) {
		Minecraft mc = Minecraft.getInstance();
		int w = noticeW, nameCol = colorOf(who), textCol = 0xFFFFFFFF, plate = 0, off = 0;
		String shown = who;
		g.pose().pushMatrix();
		g.pose().translate(left, top);
		g.pose().scale(noticeScale);
		if (noticeStyle == 0) {   // tooltip
			g.fill(0, 0, w, h, 0xFF100010);
			frame(g, 1, 1, w - 1, h - 1, 0xFF5000FF);
			frame(g, 2, 2, w - 2, h - 2, 0xFF28007F);
		} else if (noticeStyle == 1) {   // clear dark
			g.fill(0, 0, w, h, 0xB8000000);
			frame(g, 0, 0, w, h, 0xFFFFFFFF);
		} else if (noticeStyle == 2) {   // colour bar: the player's colour down the left
			g.fill(0, 0, w, h, 0xFF141416);
			frame(g, 0, 0, w, h, 0xFF46464A);
			g.fill(0, 0, 4, h, nameCol);
			off = 4;
		} else if (noticeStyle == 3) {   // parchment: the map's paper
			slice(g, MAP_PAPER, 64, 64, 6, w, h, 0xFFD6BE96);
			nameCol = darker(nameCol, 0.5F);
			textCol = 0xFF463018;
			plate = 0xFF342412;
		} else if (noticeStyle == 4) {   // recipe toast: the light grey one
			slice(g, TOAST_LIGHT, 160, 32, 3, w, h, 0xFFDEDEDE);
			nameCol = darker(nameCol, 0.45F);
			textCol = 0xFF282828;
			plate = 0xFF3C3C3C;
		} else {   // terminal
			g.fill(0, 0, w, h, 0xFF040A04);
			frame(g, 0, 0, w, h, 0xFF28A03C);
			nameCol = 0xFF6EFF82;
			textCol = 0xFF46E664;
			shown = "> " + who;
		}
		if (plate != 0) g.fill(5 + off, 5, 23 + off, 23, plate);   // a dark square for the black and white picture on a light card
		g.blit(RenderPipelines.GUI_TEXTURED, LOGO, 6 + off, 6, 0.0F, 0.0F, 16, 16, 16, 16);
		boolean shadow = noticeStyle != 3 && noticeStyle != 4;   // no shadow under dark text on a light card
		g.text(mc.font, shown, 28 + off, 4, nameCol, shadow);
		for (int i = 0; i < lines.size(); i++) g.text(mc.font, lines.get(i), 28 + off, 15 + 10 * i, textCol, shadow);
		g.pose().popMatrix();
	}

	/** The squad messages' cards, bottom right (or where /route edit put them), the newest at the bottom, 5 seconds each. In /route edit: one example to place and resize. */
	private static void notices(GuiGraphicsExtractor graphics, boolean edit) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) return;
		long now = System.currentTimeMillis();
		NOTICES.removeIf(n -> now - n.at() > noticeSecs * 1000L);
		int gw = graphics.guiWidth(), gh = graphics.guiHeight();
		int cw = Math.round(noticeW * noticeScale), gap = Math.round(4 * noticeScale);
		int right = (int) Math.max(cw, Math.min(gw, noticeX < 0 ? gw - 6 : Math.round(noticeX * gw)));
		int bottom = noticeY < 0 ? gh - 6 : Math.round(noticeY * gh);
		int textW = noticeW - (noticeStyle == 2 ? 38 : 34);   // the colour bar takes 4 more
		if (edit) {
			int h = 20 + 10 * noticeLines, ch = Math.round(h * noticeScale);
			bottom = (int) Math.max(ch, Math.min(gh, bottom));
			card(graphics, right - cw, bottom - ch, h, me(), wrapNotice(mc.font, tr("Wait for me at the fortress, I am coming with the iron and the potions, do not go in alone!"), textW, noticeLines));
			noticeL = right - cw;
			noticeT = bottom - ch;
			noticeCW = cw;
			noticeCH = ch;
			frame(graphics, noticeL - 1, noticeT - 1, noticeL + cw + 1, noticeT + ch + 1, 0xFFFFFFFF);
			for (int hx : new int[] { noticeL, noticeL + cw / 2, noticeL + cw }) for (int hy : new int[] { noticeT, noticeT + ch / 2, noticeT + ch }) {
				if (hx == noticeL + cw / 2 && hy == noticeT + ch / 2) continue;   // not in the middle
				graphics.fill(hx - 3, hy - 3, hx + 3, hy + 3, 0xFF000000);
				graphics.fill(hx - 2, hy - 2, hx + 2, hy + 2, 0xFFFFFFFF);
			}
			return;
		}
		for (int i = NOTICES.size() - 1; i >= 0; i--) {
			Notice n = NOTICES.get(i);
			List<String> lines = wrapNotice(mc.font, n.text(), textW, noticeLines);
			int h = 20 + 10 * lines.size(), ch = Math.round(h * noticeScale);
			if (bottom - ch < 0) break;
			card(graphics, right - cw, bottom - ch, h, n.who(), lines);
			bottom -= ch + gap;
		}
	}

	private static Component noticeToggle() {
		return Component.literal(tr("Chat notice") + colon()).append(Component.literal(notice ? "ON" : "OFF").withStyle(notice ? ChatFormatting.GREEN : ChatFormatting.RED));
	}

	private static final Identifier ARROW = Identifier.withDefaultNamespace("textures/item/arrow.png");

	/** The game's arrow (the bow's, 16 x 16, its tip at the top right) turned so it points up, then by the angle (radians, positive: clockwise). */
	private static boolean compassOk(Minecraft mc) {
		if (compassPictures == null) compassPictures = mc.getResourceManager().getResource(Identifier.withDefaultNamespace("textures/item/compass_00.png")).isPresent();
		return compassPictures;
	}

	/** The pointer turned to angle (radians, positive to the right) at the centre cx, cy, isz pixels big: the game's arrow, the game's compass (its 32 pictures, 0 = north) or a point. */
	private static void pointerAt(GuiGraphicsExtractor g, int ptr, int cx, int cy, int isz, float angle, int col) {
		g.pose().pushMatrix();
		g.pose().translate(cx, cy);
		g.pose().scale(isz / 16.0F);
		if (ptr == 0) {
			g.pose().rotate(angle - (float) Math.toRadians(45));
			g.blit(RenderPipelines.GUI_TEXTURED, ARROW, -8, -8, 0.0F, 0.0F, 16, 16, 16, 16);
		} else if (ptr == 1) {
			int f = Math.floorMod(Math.round((float) Math.toDegrees(angle) / 360.0F * 32), 32);
			g.blit(RenderPipelines.GUI_TEXTURED, Identifier.withDefaultNamespace(String.format("textures/item/compass_%02d.png", f)), -8, -8, 0.0F, 0.0F, 16, 16, 16, 16);
		} else {
			g.pose().rotate(angle);
			for (int y = -7; y <= 5; y++) {   // a point: a tip, widening to the back, with a notch
				int hw = Math.round((y + 7) * 5.5F / 13), gap = y >= 3 ? y - 2 : 0;
				if (gap == 0) g.fill(-hw, y, hw + 1, y + 1, col);
				else {
					g.fill(-hw, y, -gap, y + 1, col);
					g.fill(gap + 1, y, hw + 1, y + 1, col);
				}
			}
		}
		g.pose().popMatrix();
	}

	/** HSV (0..1 each) to 0xRRGGBB. */
	private static int hsv(float h, float s, float v) {
		float r, g, b, f = (h * 6) % 6, c = v * s, x = c * (1 - Math.abs(f % 2 - 1)), m = v - c;
		if (f < 1) { r = c; g = x; b = 0; } else if (f < 2) { r = x; g = c; b = 0; } else if (f < 3) { r = 0; g = c; b = x; }
		else if (f < 4) { r = 0; g = x; b = c; } else if (f < 5) { r = x; g = 0; b = c; } else { r = c; g = 0; b = x; }
		return Math.round((r + m) * 255) << 16 | Math.round((g + m) * 255) << 8 | Math.round((b + m) * 255);
	}

	/** /route edit: drag the box anywhere, its corners to resize it, the colour wheel for its text, a bar for its background. Reset: top middle, size 1, yellow, default background. */
	static class MoveScreen extends Screen {
		private static final int R = 26;   // the wheel's radius
		private static final int PW = 156;   // the panel's content width
		private int px = 14;   // where the content starts: on the left, or on the right when the panel is moved there
		private int drag = 0;   // 11 to 14: the notice card (move, corner, width, height); 1 moving, 2 resizing (a corner), 3 resizing around the middle (top or bottom handle), 4 wheel, 5 brightness, 6 background
		private double grabX, grabY;   // moving: where the box was grabbed; resizing: the opposite corner, which stays put
		private boolean right, bottom;   // resizing: which corner is dragged
		private boolean nRight, nBottom;   // the same, for the notice card
		private float hue, sat, val;
		private int wx, wy, sx, sy, by;   // the wheel's middle, the brightness bar's top left, the background bar's height

		private final Screen parent;   // the keys window when opened from it, which comes back on Done

		MoveScreen(Screen parent) {
			super(Component.literal("Base Scout Route"));
			this.parent = parent;
			readColor();
		}

		private void readColor() {   // the colour now, as hue, saturation and brightness
			float r = (hudColor >> 16 & 255) / 255f, g = (hudColor >> 8 & 255) / 255f, b = (hudColor & 255) / 255f;
			float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), d = max - min;
			val = max;
			sat = max == 0 ? 0 : d / max;
			float h = d == 0 ? 0 : max == r ? ((g - b) / d) % 6 : max == g ? (b - r) / d + 2 : (r - g) / d + 4;
			hue = ((h / 6) % 1 + 1) % 1;
		}

		@Override
		protected void init() {   // a panel on a side, so the middle of the screen stays free to drag the boxes
			px = panelRight ? this.width - PW - 14 : 14;
			this.addRenderableWidget(Button.builder(Component.literal(panelRight ? "<" : ">"), b -> {
				panelRight = !panelRight;
				save();
				this.rebuildWidgets();
			}).pos(px + PW - 16, 8).size(16, 14).tooltip(Tooltip.create(Component.literal(tr("Moves this panel to the other side of the screen.")))).build());
			this.addRenderableWidget(Button.builder(Component.literal(tr("Box: ") + tr(BOX_STYLES[boxStyle])), b -> {
				boxStyle = (boxStyle + 1) % BOX_STYLES.length;
				b.setMessage(Component.literal(tr("Box: ") + tr(BOX_STYLES[boxStyle])));
				save();
			}).pos(px, 36).size(PW, 20).build());
			this.addRenderableWidget(Button.builder(Component.literal(tr("Pointer: ") + tr(POINTERS[pointer])), b -> {
				pointer = (pointer + 1) % POINTERS.length;
				b.setMessage(Component.literal(tr("Pointer: ") + tr(POINTERS[pointer])));
				save();
			}).pos(px, 58).size(PW, 20).build());
			this.addRenderableWidget(Button.builder(noticeToggle(), b -> {
				notice = !notice;
				b.setMessage(noticeToggle());
				save();
			}).pos(px, 184).size(PW, 20).build());
			this.addRenderableWidget(Button.builder(Component.literal(tr("Design: ") + tr(NOTICE_STYLES[noticeStyle])), b -> {
				noticeStyle = (noticeStyle + 1) % NOTICE_STYLES.length;
				b.setMessage(Component.literal(tr("Design: ") + tr(NOTICE_STYLES[noticeStyle])));
				save();
			}).pos(px, 206).size(PW, 20).build());
			this.addRenderableWidget(Button.builder(Component.literal(tr("Reset")), b -> {
				hudX = -1;
				hudY = -1;
				hudScale = 1;
				hudColor = 0xFFFF55;
				hudBg = 0x90;
				boxStyle = 0;
				pointer = 0;
				noticeX = -1;
				noticeY = -1;
				noticeScale = 1;
				noticeW = 150;
				noticeLines = 4;
				readColor();
				save();
				this.rebuildWidgets();   // the buttons' texts
			}).pos(px, 232).size(76, 20).build());
			this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> this.onClose()).pos(px + 80, 232).size(76, 20).build());
			wx = px + R + 2;
			wy = 84 + R;
			sx = wx + R + 10;
			sy = wy - R;
			by = wy + R + 10;
		}

		@Override
		public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
			// nothing: the game stays visible, to see where the box goes
		}

		@Override
		public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
			graphics.fill(px - 8, 6, px + PW + 8, this.height - 6, 0x96000000);   // the panel
			frame(graphics, px - 8, 6, px + PW + 8, this.height - 6, 0xFF6E6E6E);
			super.extractRenderState(graphics, mouseX, mouseY, delta);
			graphics.centeredText(this.font, tr("Edit the boxes"), px + PW / 2 - 8, 12, 0xFFFFD85A);
			titled(graphics, "Top box", 26);
			titled(graphics, "Chat cards", 172);
			int mid = panelRight ? (px - 8) / 2 : (px + PW + 8 + this.width) / 2;   // the middle of what the panel leaves free
			graphics.centeredText(this.font, tr("Drag a box to move it, a corner to resize it, the notice's middle handles to stretch it"), mid, this.height - 70, 0xFFFFFFFF);
			graphics.centeredText(this.font, tr("Reset: top, normal size, yellow · Done or Esc"), mid, this.height - 58, 0xFFAAAAAA);
			for (int dy = -R; dy < R; dy += 2) for (int dx = -R; dx < R; dx += 2) {   // the wheel: hue around, saturation outwards
				double d = Math.hypot(dx + 1, dy + 1);
				if (d > R) continue;
				float h = (float) ((Math.atan2(dy + 1, dx + 1) / (2 * Math.PI) + 1) % 1);
				graphics.fill(wx + dx, wy + dy, wx + dx + 2, wy + dy + 2, 0xFF000000 | hsv(h, (float) (d / R), val));
			}
			for (int i = 0; i < 2 * R; i += 2) graphics.fill(sx, sy + i, sx + 8, sy + i + 2, 0xFF000000 | hsv(hue, sat, 1 - i / (2f * R)));   // brightness, light at the top
			int px = wx + (int) Math.round(Math.cos(hue * 2 * Math.PI) * sat * R), py = wy + (int) Math.round(Math.sin(hue * 2 * Math.PI) * sat * R);
			graphics.fill(px - 2, py - 2, px + 2, py + 2, 0xFF000000);   // what's picked
			graphics.fill(px - 1, py - 1, px + 1, py + 1, 0xFFFFFFFF);
			int ty = sy + Math.round((1 - val) * (2 * R - 1));
			graphics.fill(sx - 2, ty - 1, sx + 10, ty + 1, 0xFFFFFFFF);
			graphics.fill(sx + 14, sy, sx + 30, sy + 16, 0xFF000000 | hudColor);   // the colour itself
			int at = px + Math.round(hudBg * PW / 255f);   // the background's opacity: a bar to drag
			graphics.fill(px, by + 2, px + PW, by + 4, 0xFF555555);
			graphics.fill(px, by + 2, at, by + 4, 0xFFFFFFFF);
			graphics.fill(at - 2, by - 2, at + 2, by + 8, 0xFFFFFFFF);
			graphics.centeredText(this.font, trf("Background: %d%%", Math.round(hudBg * 100 / 255f)), px + PW / 2, by + 11, 0xFFFFFFFF);
			if (drag == 1) graphics.fill(this.width / 2, 0, this.width / 2 + 1, this.height, hudX == 0.5f ? 0xFF55FF55 : 0x60FFFFFF);   // the middle line, green when centred
			box(graphics, true);
			notices(graphics, true);
		}

		private void titled(GuiGraphicsExtractor g, String en, int y) {   // a section's title and a line after it
			String h = tr(en);
			g.text(this.font, h, px, y, 0xFFFFD85A);
			g.fill(px + this.font.width(h) + 6, y + 4, px + PW, y + 5, 0xFF555555);
		}

		/** The notice card under the mouse: 11 its body (move), 12 a corner (resize), 13 a side's middle (width), 14 the top's or bottom's middle (height); 0 none. */
		private int cardHit(double mx, double my) {
			double l = noticeL, r = noticeL + noticeCW, t = noticeT, b = noticeT + noticeCH;
			if (noticeCW == 0) return 0;
			boolean nearX = Math.abs(mx - l) <= 4 || Math.abs(mx - r) <= 4, nearY = Math.abs(my - t) <= 4 || Math.abs(my - b) <= 4;
			nRight = Math.abs(mx - r) < Math.abs(mx - l);
			nBottom = Math.abs(my - b) < Math.abs(my - t);
			if (nearX && nearY) {
				grabX = nRight ? l : r;
				grabY = nBottom ? t : b;
				return 12;
			}
			if (nearX && Math.abs(my - (t + b) / 2) <= 7) {
				grabX = nRight ? l : r;
				return 13;
			}
			if (nearY && Math.abs(mx - (l + r) / 2) <= 7) {
				grabY = nBottom ? t : b;
				return 14;
			}
			if (mx >= l && mx <= r && my >= t && my <= b) {
				grabX = mx - l;
				grabY = my - t;
				return 11;
			}
			return 0;
		}

		private void pick(double mx, double my) {   // a click or drag on the wheel or a bar
			if (drag == 6) {
				hudBg = (int) Math.round(Math.max(0, Math.min(1, (mx - px) / PW)) * 255);
				return;
			}
			if (drag == 4) {
				double dx = mx - wx, dy = my - wy;
				hue = (float) ((Math.atan2(dy, dx) / (2 * Math.PI) + 1) % 1);
				sat = (float) Math.min(1, Math.hypot(dx, dy) / R);
			} else {
				val = (float) Math.max(0, Math.min(1, 1 - (my - sy) / (2.0 * R)));
			}
			hudColor = hsv(hue, sat, val);
		}

		@Override
		public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
			if (super.mouseClicked(event, doubleClick)) return true;
			double mx = event.x(), my = event.y();
			right = Math.abs(mx - (boxL + boxW)) < Math.abs(mx - boxL);
			bottom = Math.abs(my - (boxT + boxH)) < Math.abs(my - boxT);
			if (Math.hypot(mx - wx, my - wy) <= R + 2) drag = 4;
			else if (mx >= sx - 2 && mx <= sx + 10 && my >= sy - 2 && my <= sy + 2 * R + 2) drag = 5;
			else if (mx >= px - 4 && mx <= px + PW + 4 && my >= by - 4 && my <= by + 10) drag = 6;
			else if (Math.abs(mx - (right ? boxL + boxW : boxL)) <= 4 && Math.abs(my - (bottom ? boxT + boxH : boxT)) <= 4) {
				drag = 2;
				grabX = right ? boxL : boxL + boxW;
				grabY = bottom ? boxT : boxT + boxH;
			} else if (Math.abs(mx - (boxL + boxW / 2.0)) <= 7 && (Math.abs(my - boxT) <= 4 || Math.abs(my - (boxT + boxH)) <= 4)) {
				drag = 3;
				grabX = boxL + boxW / 2.0;   // the middle, which stays put
				grabY = boxT + boxH / 2.0;
			} else if ((drag = cardHit(mx, my)) != 0) {
				// the notice card: cardHit set what it needs
			} else if (mx >= boxL && mx <= boxL + boxW && my >= boxT && my <= boxT + boxH) {
				drag = 1;
				grabX = mx - boxL;
				grabY = my - boxT;
			} else return mx >= px - 8 && mx <= px + PW + 8;   // the panel's empty parts take the click, so nothing is grabbed under it
			if (drag >= 4 && drag <= 6) pick(mx, my);
			return true;
		}

		@Override
		public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
			double mx = event.x(), my = event.y();
			if (drag == 0) return super.mouseDragged(event, dx, dy);
			if (drag >= 4 && drag <= 6) pick(mx, my);
			else if (drag == 11) {   // the notice card moves
				double left = clampD(mx - grabX, 0, this.width - noticeCW), top = clampD(my - grabY, 0, this.height - noticeCH);
				noticeX = (float) ((left + noticeCW) / this.width);
				noticeY = (float) ((top + noticeCH) / this.height);
			} else if (drag == 12) {   // a corner: all of it grows, keeping its shape
				double bw1 = noticeW, bh1 = 20 + 10 * noticeLines;
				noticeScale = (float) clampD(Math.max(Math.abs(mx - grabX) / bw1, Math.abs(my - grabY) / bh1), 0.5, 3);
				double w = bw1 * noticeScale, h = bh1 * noticeScale, left = nRight ? grabX : grabX - w, top = nBottom ? grabY : grabY - h;
				noticeX = (float) ((left + w) / this.width);
				noticeY = (float) ((top + h) / this.height);
			} else if (drag == 13) {   // a side: wider or narrower, the text keeps its size
				noticeW = (int) clampD(Math.round(Math.abs(mx - grabX) / noticeScale), 90, 300);
				double w = noticeW * noticeScale, left = nRight ? grabX : grabX - w;
				noticeX = (float) ((left + w) / this.width);
			} else if (drag == 14) {   // the top or the bottom: room for more or fewer lines
				noticeLines = (int) clampD(Math.round((Math.abs(my - grabY) / noticeScale - 20) / 10), 1, 8);
				double h = (20 + 10 * noticeLines) * noticeScale, top = nBottom ? grabY : grabY - h;
				noticeY = (float) ((top + h) / this.height);
			} else if (drag == 2) {   // the box grows from the opposite corner, keeping its shape
				hudScale = (float) Math.max(0.5, Math.min(3, Math.max(Math.abs(mx - grabX) / baseW, Math.abs(my - grabY) / baseH)));
				double w = baseW * hudScale, h = baseH * hudScale, left = right ? grabX : grabX - w, top = bottom ? grabY : grabY - h;
				hudX = (float) ((left + w / 2) / this.width);
				hudY = (float) (top / this.height);
			} else if (drag == 3) {   // the box grows or shrinks around its middle
				hudScale = (float) Math.max(0.5, Math.min(3, 2 * Math.abs(my - grabY) / baseH));
				hudX = (float) (grabX / this.width);
				hudY = (float) ((grabY - baseH * hudScale / 2) / this.height);
			} else {
				double left = Math.max(0, Math.min(this.width - boxW, mx - grabX)), top = Math.max(0, Math.min(this.height - boxH, my - grabY));
				hudX = (float) ((left + boxW / 2.0) / this.width);
				if (Math.abs(left + boxW / 2.0 - this.width / 2.0) <= 8) hudX = 0.5f;   // close to the middle: snaps to it
				hudY = (float) (top / this.height);
			}
			return true;
		}

		@Override
		public boolean mouseReleased(MouseButtonEvent event) {
			if (drag == 0) return super.mouseReleased(event);
			drag = 0;
			save();
			return true;
		}

		@Override
		public void onClose() {
			save();
			Minecraft.getInstance().gui.setScreen(parent);
		}
	}

	/** /route paste alone: a box to paste a code of any length in (the chat stops at 256 characters). */
	/** /route gui, Mod Menu's config button or its key in Controls: a key for each action, with Ctrl / Shift / Alt if wanted. */
	static class KeysScreen extends Screen {
		private static int page = 0, savedPage = 0, stopPage = 0;   // the page (0 route, 1 keys, 2 display, 3 sounds and tips, 4 saved routes, 5 team, 6 squad chat), the pages of saved routes and of stops
		private static String friend = "", draft = "";   // the friend's name (Team) and the squad message being typed
		private Button chatTab, teamTab, sendButton;
		private EditBox friendBox;
		private String teamShown = "";   // the Team page's state when its buttons were made
		private static int detail = -1;   // the stop whose details the Route page shows (-1: the list)
		private static int chatScroll = 0, chatSeen = 0;   // lines scrolled up from the newest; chatTotal when last wrapped
		private List<String[]> chatLines;   // the chat wrapped: { line, its sender on a message's first line }
		private int chatWrapped = -1;
		private static int teamPage = 0;
		private static String renaming = null, newName = "";   // the saved route being renamed (its name becomes a box), and the name typed
		private static String status = "", name = "", sure = null;   // a word after an action, the name being typed, the route whose Delete was clicked once
		private final Screen parent;
		private final Button[] buttons = new Button[4];
		private int waiting = -1;   // the action whose key is being picked
		private int top;   // the window's top

		KeysScreen(Screen parent) {
			super(Component.literal("Base Scout Route"));
			this.parent = parent;
		}

		@Override
		protected void init() {
			int x = this.width / 2, sx = x - 214;
			top = Math.max(6, this.height / 2 - 113);
			String[] tabs = { tr("Route"), tr("Keys"), tr("Display"), tr("Sounds and tips"), trf("Saved routes (%d)", SAVED.size()), teamLabel(), chatLabel() };
			for (int t = 0; t < 7; t++) {   // the sidebar
				int p = t;
				Button tab = this.addRenderableWidget(Button.builder(Component.literal(tabs[t]), b -> {
					page = p;
					status = "";
					sure = null;
					renaming = null;
					status = "";
					detail = -1;
					reopen();
				}).pos(sx, top + 16 + t * 22).size(130, 20).build());
				tab.active = page != t;   // the open one
				if (t == 5) tab.setTooltip(tip("Your squad sees when you reach a stop (by /msg)."));
				if (t == 6) tab.setTooltip(tip("Your squad's messages (by /msg)."));
				if (t == 5) teamTab = tab;
				if (t == 6) chatTab = tab;
			}
			for (int l = 0; l < 2; l++) {   // EN / FR, top right of the window: the one in use is greyed
				String lng = l == 0 ? "en" : "fr";
				Button lb = this.addRenderableWidget(Button.builder(Component.literal(lng.toUpperCase(Locale.ROOT)), b -> {
					Lang.pick = lng;
					status = "";
					sure = null;
					save();
					reopen();
				}).pos(x - 66 + 222 + l * 30, top - 2).size(28, 16).build());
				lb.active = fr() != (l == 1);
			}
			Button wipe = this.addRenderableWidget(Button.builder(Component.literal("\u0000clear".equals(sure) ? tr("Sure?") : tr("Clear route")), b -> {   // the route now (clicked twice)
				if ("\u0000clear".equals(sure)) {
					routeName = null;
					STOPS.clear();
					next = 0;
					code = null;
					save();
					status = tr("Route cleared");
					sure = null;
				} else sure = "\u0000clear";
				reopen();
			}).pos(sx, top + 182).size(130, 20).tooltip(tip("Forgets the route you have (click twice).")).build());   // a gap under the pages
			wipe.active = !STOPS.isEmpty();
			this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> this.onClose()).pos(sx, top + 206).size(130, 20).build());
			page = Math.max(0, Math.min(6, page));
			int cx = x - 66;   // the page, right of the sidebar
			if (page == 0) stopsPage(cx);
			else if (page == 1) keysPage(cx);
			else if (page == 2) displayPage(cx);
			else if (page == 3) soundsPage(cx);
			else if (page == 4) routesPage(cx);
			else if (page == 5) teamPage(cx);
			else chatPage(cx);
		}

		private static Tooltip tip(String en) {   // what a button does, shown when the mouse rests on it
			return Tooltip.create(Component.literal(tr(en)));
		}

		/** A gold title with a line to the end of its column. */
		private void heading(GuiGraphicsExtractor g, String en, int x, int y, int w) {
			String h = tr(en);
			g.text(this.font, h, x, y, 0xFFFFD85A);
			g.fill(x + this.font.width(h) + 6, y + 4, x + w, y + 5, 0xFF555555);
		}

		private static String teamLabel() {
			return trf("Team (%d)", SQUAD.size()) + (ROUTES_IN.isEmpty() && INVITES.isEmpty() ? "" : " ✉");
		}

		/** What the Team page's buttons depend on. */
		private static String teamState() {
			StringBuilder s = new StringBuilder();
			for (String[] r : teamRows()) s.append(r[0]).append(r[1]).append('\n');
			return s.append(leader).append(INVITED).append(autoShare).append(STOPS.isEmpty()).append(Minecraft.getInstance().player != null).toString();
		}

		/** The open window follows the squad: labels, the Send button, and the Team page made again when it changed. */
		@Override
		public void tick() {
			super.tick();
			teamTab.setMessage(Component.literal(teamLabel()));
			chatTab.setMessage(Component.literal(chatLabel()));
			if (page == 6) updateSend();
			if (page == 5 && !teamState().equals(teamShown)) {
				boolean typing = this.getFocused() == friendBox;   // keep typing where we were
				int cursor = friendBox.getCursorPosition();
				this.rebuildWidgets();
				if (typing) {
					this.setFocused(friendBox);
					friendBox.setCursorPosition(cursor);
					friendBox.setHighlightPos(cursor);
				}
			}
		}

		private static String chatLabel() {
			return tr("Squad chat") + (chatUnread ? " ✉" : "");
		}

		/** The squad's last messages (drawn below), a box to type one and Send (or Enter). */
		private void chatPage(int cx) {
			EditBox box = new EditBox(this.font, cx, top + 206, 220, 20, Component.literal(tr("Message")));
			box.setMaxLength(120);   // fits /msg's 256 characters with the names
			box.setValue(draft);
			box.setResponder(v -> draft = v);
			this.addRenderableWidget(box);
			this.setFocused(box);
			sendButton = this.addRenderableWidget(Button.builder(Component.literal(tr("Send")), b -> sendDraft()).pos(cx + 224, top + 206).size(56, 20).build());
			updateSend();
		}

		/** Send: off without a squad, and with the seconds left during a cooldown. */
		private void updateSend() {
			long left = cooldown();
			sendButton.setMessage(Component.literal(left > 0 ? (left + 999) / 1000 + " s" : tr("Send")));
			sendButton.active = left == 0 && Minecraft.getInstance().player != null && !SQUAD.isEmpty();
		}

		private void sendDraft() {
			if (Minecraft.getInstance().player == null || SQUAD.isEmpty() || cooldown() > 0) return;
			say(draft);
			draft = "";
			chatScroll = 0;
			reopen();
		}

		/** Cuts a text into lines no wider than the width, at a space when there is one near the end. */
		private List<String> wrap(String text, int width) {
			List<String> lines = new ArrayList<>();
			while (this.font.width(text) > width) {
				int n = text.length() - 1;
				while (n > 1 && this.font.width(text.substring(0, n)) > width) n--;
				int space = text.lastIndexOf(' ', n);
				if (space > n / 2) n = space;
				lines.add(text.substring(0, n));
				text = text.substring(n).strip();
			}
			lines.add(text);
			return lines;
		}

		/** Wraps the messages again when one came; scrolled up, the same lines stay in view. */
		private void wrapChat() {
			if (chatWrapped == chatTotal) return;
			chatWrapped = chatTotal;
			chatLines = new ArrayList<>();
			int fresh = 0;
			for (int i = 0; i < CHAT.size(); i++) {
				String who = CHAT.get(i)[0];
				List<String> lines = wrap(who + ": " + CHAT.get(i)[1], 280);
				for (int l = 0; l < lines.size(); l++) chatLines.add(new String[] { lines.get(l), l == 0 ? who : null });
				if (i >= CHAT.size() - (chatTotal - chatSeen)) fresh += lines.size();
			}
			if (chatScroll > 0) chatScroll += fresh;
			chatSeen = chatTotal;
		}

		/** The newest at the bottom, 16 lines of them; the mouse wheel goes back. */
		private void drawChat(GuiGraphicsExtractor graphics, int cx) {
			wrapChat();
			chatScroll = Math.min(chatScroll, Math.max(0, chatLines.size() - 16));
			graphics.text(this.font, SQUAD.isEmpty() ? tr("No squad now: invite a friend on the Team page.") : chatScroll > 0 ? tr("Older messages: wheel down for the newest.") : "", cx, top + 18, 0xFFAAAAAA);
			for (int i = chatLines.size() - 1 - chatScroll, y = top + 194; i >= 0 && y >= top + 30; i--, y -= 10) {
				String line = chatLines.get(i)[0], who = chatLines.get(i)[1];
				if (who != null && line.startsWith(who)) {
					graphics.text(this.font, who, cx, y, colorOf(who));
					graphics.text(this.font, line.substring(who.length()), cx + this.font.width(who), y, 0xFFFFFFFF);
				} else graphics.text(this.font, line, cx, y, 0xFFFFFFFF);
			}
		}

		@Override
		public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
			if (page != 6 || scrollY == 0) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
			chatScroll = Math.max(0, chatScroll + (scrollY > 0 ? 3 : -3));   // up: older (the top is checked when drawn)
			return true;
		}

		/** A click on a stop's row (Route page) opens its details. */
		@Override
		public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
			if (super.mouseClicked(event, doubleClick)) return true;
			int cx = this.width / 2 - 66;
			double row = event.y() - (top + 34);
			if (page != 0 || detail >= 0 || row < 0 || row >= 120 || event.x() < cx || event.x() > cx + 246) return false;
			int k = stopPage * 4 + (int) row / 30;
			if (k >= STOPS.size()) return false;
			detail = k;
			reopen();
			return true;
		}

		/** How far and which way a stop is, from the player. */
		private static String away(Stop s, Minecraft mc) {
			double dx = s.x() + 0.5 - mc.player.getX(), dz = s.z() + 0.5 - mc.player.getZ();
			int dir = Math.floorMod((int) Math.round(Math.atan2(dx, -dz) / (Math.PI / 4)), 8);
			return Math.round(Math.hypot(dx, dz)) + " " + tr("blocks") + " " + (fr() ? new String[] { "N", "NE", "E", "SE", "S", "SO", "O", "NO" } : new String[] { "N", "NE", "E", "SE", "S", "SW", "W", "NW" })[dir];
		}

		/** One stop's details, instead of the list. */
		private void drawStop(GuiGraphicsExtractor graphics, int cx) {
			Minecraft mc = Minecraft.getInstance();
			Stop s = STOPS.get(detail);
			graphics.text(this.font, (detail + 1) + ". " + tr(s.name()) + (detail < next ? tr("  (done)") : detail == next ? tr("  (next)") : ""), cx, top + 22, 0xFFFFFF55);
			int y = top + 40;
			graphics.text(this.font, tr("Coordinates:") + " x " + s.x() + "  z " + s.z(), cx, y, 0xFFFFFFFF);
			if (s.y() != null) graphics.text(this.font, tr("Height:") + " Y " + s.y(), cx, y += 12, 0xFFFFFFFF);
			graphics.text(this.font, mc.player != null && inDim(mc) ? tr("From you:") + " " + away(s, mc) : trf("In the %s", dimName()), cx, y += 12, 0xFFFFFFFF);
			String tip = about(s.name());
			if (!tip.isEmpty()) graphics.text(this.font, tip, cx, y += 18, 0xFF55FFFF);
			if (!squadMarks) return;
			graphics.text(this.font, tr("Reached by:"), cx, y += 18, 0xFFAAAAAA);
			int x = cx + this.font.width(tr("Reached by:") + " ");
			boolean nobody = true;
			for (Map.Entry<String, Set<String>> e : SQUAD_DONE.getOrDefault(myHave(), Map.of()).entrySet()) {
				String who = e.getKey();
				if (!SQUAD.contains(who) || !e.getValue().contains(s.x() + "," + s.z())) continue;
				if (x + this.font.width(who) > cx + 280) {
					x = cx;
					y += 11;
				}
				graphics.text(this.font, who, x, y, colorOf(who));
				x += this.font.width(who + "  ");
				nobody = false;
			}
			if (nobody) graphics.text(this.font, tr("nobody in your squad yet"), x, y, 0xFFAAAAAA);
		}

		/** Friends (with the mod): add, invite to the squad, remove; invites received: accept, decline; leave the squad. */
		private void teamPage(int cx) {
			boolean in = Minecraft.getInstance().player != null;
			teamShown = teamState();
			EditBox box = friendBox = new EditBox(this.font, cx, top + 34, 172, 20, Component.literal(tr("Friend's name")));
			box.setMaxLength(16);
			box.setValue(friend);
			box.setResponder(v -> friend = v);
			this.addRenderableWidget(box);
			this.addRenderableWidget(Button.builder(Component.literal(tr("Add friend")), b -> {
				String f = friend.trim();
				if (!f.matches("[A-Za-z0-9_]{1,16}")) status = tr("Type a player's name");
				else if (FRIENDS.stream().anyMatch(f::equalsIgnoreCase)) status = trf("%s is already there", f);
				else {
					FRIENDS.add(f);
					save();
					status = trf("Added %s", f);
					friend = "";
				}
				reopen();
			}).pos(cx + 176, top + 34).size(104, 20).tooltip(tip("Adds a friend who has the mod, so you can invite them.")).build());
			List<String[]> rows = teamRows();
			int pages = Math.max(1, (rows.size() + 4) / 5);
			teamPage = Math.max(0, Math.min(teamPage, pages - 1));
			for (int i = 0; i < 5 && teamPage * 5 + i < rows.size(); i++) {
				String[] r = rows.get(teamPage * 5 + i);
				String n = r[1];
				int ry = top + 62 + i * 22;
				if (r[0].equals("route")) {
					this.addRenderableWidget(Button.builder(Component.literal(tr("Load it")), b -> {
						loadFrom(n);
						status = trf("Loaded %s's route", n);
						reopen();
					}).pos(cx + 176, ry).size(50, 20).tooltip(tip("Loads the route they sent you.")).build());
					this.addRenderableWidget(Button.builder(Component.literal(tr("Ignore")), b -> {
						ROUTES_IN.remove(n);
						reopen();
					}).pos(cx + 228, ry).size(52, 20).tooltip(tip("Drops the route they sent you.")).build());
				} else if (r[0].equals("invite")) {
					this.addRenderableWidget(Button.builder(Component.literal(tr("Accept")), b -> {
						accept(n);
						status = trf("You joined %s's squad", n);
						reopen();
					}).pos(cx + 142, ry).size(44, 20).tooltip(tip("Joins their squad.")).build());
					this.addRenderableWidget(Button.builder(Component.literal(tr("Decline")), b -> {
						decline(n);
						status = "";
						reopen();
					}).pos(cx + 188, ry).size(50, 20).tooltip(tip("Says no to the invite.")).build());
					this.addRenderableWidget(Button.builder(Component.literal(tr("Block")), b -> {
						block(n);
						status = trf("Blocked %s", n);
						reopen();
					}).pos(cx + 240, ry).size(40, 20).tooltip(tip("Ignores this player's invites, routes and messages.")).build());
				} else if (r[0].equals("blocked")) {
					this.addRenderableWidget(Button.builder(Component.literal(tr("Unblock")), b -> {
						BLOCKED.remove(n);
						save();
						status = trf("Unblocked %s", n);
						reopen();
					}).pos(cx + 216, ry).size(64, 20).tooltip(tip("Lets this player's invites, routes and messages through again.")).build());
				} else if (r[0].equals("squad") && (SQUAD.isEmpty() || me().equals(leader))) {
					this.addRenderableWidget(Button.builder(Component.literal(tr("Auto-share route:") + " " + (autoShare ? "ON" : "OFF")), b -> {
						autoShare = !autoShare;
						save();
						reopen();
					}).pos(cx + 152, ry).size(128, 20).tooltip(tip("The leader's route goes by itself to everyone who joins the squad.")).build());
				} else if (r[0].equals("member") && in) {
					boolean lead = me().equals(leader);
					Button share = this.addRenderableWidget(Button.builder(Component.literal(tr("Share")), b -> {   // the route now, to this member only
						int sn = shareTo(routeJson(), routeName, n);
						status = sn < 0 ? shareError(sn) : trf("Sent to %s", n);
						reopen();
					}).pos(lead ? cx + 188 : cx + 232, ry).size(46, 20).tooltip(tip("Sends the route you have to this player only, by private message.")).build());
					share.active = !STOPS.isEmpty();
					if (lead) this.addRenderableWidget(Button.builder(Component.literal(("\u0001" + n).equals(sure) ? tr("Sure?") : tr("Kick")), b -> {   // clicked twice
						if (("\u0001" + n).equals(sure)) {
							kick(n);
							status = trf("Removed %s from the squad", n);
							sure = null;
						} else sure = "\u0001" + n;
						reopen();
					}).pos(cx + 238, ry).size(42, 20).tooltip(tip("Removes this member from the squad (click twice).")).build());
				} else if (r[0].equals("friend")) {
					Button fshare = this.addRenderableWidget(Button.builder(Component.literal(tr("Share")), b -> {   // the route now, to this friend only
						int sn = shareTo(routeJson(), routeName, n);
						status = sn < 0 ? shareError(sn) : trf("Sent to %s", n);
						reopen();
					}).pos(cx + 130, ry).size(44, 20).tooltip(tip("Sends the route you have to this friend (they need you in their friends too).")).build());
					fshare.active = !STOPS.isEmpty();
					Button inv = this.addRenderableWidget(Button.builder(Component.literal(tr("Invite")), b -> {
						invite(n);
						status = trf("Invite sent to %s", n);
						reopen();
					}).pos(cx + 176, ry).size(50, 20).tooltip(tip("Invites this friend to your squad.")).build());
					inv.active = in && !SQUAD.contains(n) && !INVITED.contains(n);
					this.addRenderableWidget(Button.builder(Component.literal(tr("Remove")), b -> {
						FRIENDS.remove(n);
						save();
						status = trf("Removed %s", n);
						reopen();
					}).pos(cx + 228, ry).size(52, 20).tooltip(tip("Takes this friend off your list.")).build());
				}
			}
			Button out = this.addRenderableWidget(Button.builder(Component.literal(tr("Leave squad")), b -> {
				leave();
				status = tr("You left the squad");
				reopen();
			}).pos(cx, top + 206).size(100, 20).tooltip(tip("Leaves the squad you are in.")).build());
			out.active = in && !SQUAD.isEmpty();
			Button give = this.addRenderableWidget(Button.builder(Component.literal(tr("Send route to squad")), b -> {
				int n = routeToSquad();
				status = n < 0 ? tr("This route is too long for /msg") : n == 0 ? tr("Everyone in the squad has it") : trf(n == 1 ? "Sent to %d member" : "Sent to %d members", n);
				reopen();
			}).pos(cx + 104, top + 206).size(120, 20).tooltip(tip("Sends the route you have, with its name, to the members who don't have it yet.")).build());
			give.active = in && !SQUAD.isEmpty() && !STOPS.isEmpty();
			if (pages > 1) for (int d = -1; d <= 1; d += 2) {
				int by = d;
				Button turn = this.addRenderableWidget(Button.builder(Component.literal(d < 0 ? "<" : ">"), b -> {
					teamPage += by;
					reopen();
				}).pos(d < 0 ? cx + 228 : cx + 260, top + 206).size(20, 20).build());
				turn.active = d < 0 ? teamPage > 0 : teamPage < pages - 1;
			}
		}

		/** The Team page's rows: invites received first, then friends. */
		private static List<String[]> teamRows() {
			List<String[]> rows = new ArrayList<>();
			for (String n : INVITES) rows.add(new String[] { "invite", n });
			for (String n : ROUTES_IN.keySet()) rows.add(new String[] { "route", n });
			if (!SQUAD.isEmpty() || !FRIENDS.isEmpty()) {   // Auto-share can be set before inviting anyone
				rows.add(new String[] { "squad", trf("Squad (%d)", SQUAD.size()) + (me().equals(leader) ? tr(" · you lead it") : "") });
				for (String n : SQUAD) rows.add(new String[] { "member", n });
			}
			List<String> others = FRIENDS.stream().filter(f -> !SQUAD.contains(f)).toList();
			if (!others.isEmpty()) {
				rows.add(new String[] { "head", tr("Friends") });
				for (String n : others) rows.add(new String[] { "friend", n });
			}
			if (!BLOCKED.isEmpty()) {
				rows.add(new String[] { "head", tr("Blocked") });
				for (String n : BLOCKED) rows.add(new String[] { "blocked", n });
			}
			return rows;
		}

		/** The route's stops (4 a page): Go makes one the next stop. */
		private void stopsPage(int cx) {
			if (detail >= STOPS.size()) detail = -1;
			if (detail >= 0) {   // one stop's details: Back to the list, and Go
				this.addRenderableWidget(Button.builder(Component.literal(tr("Back")), b -> {
					detail = -1;
					reopen();
				}).pos(cx, top + 206).size(60, 20).build());
				Button go = this.addRenderableWidget(Button.builder(Component.literal(tr("Go")), b -> {
					next = detail;
					shown = true;
					save();
					reopen();
				}).pos(cx + 64, top + 206).size(60, 20).tooltip(tip("Makes this stop the next one.")).build());
				go.active = detail != next;
				return;
			}
			this.addRenderableWidget(Button.builder(Component.literal(tr("Paste a route")), b -> Minecraft.getInstance().gui.setScreen(new PasteScreen()))
					.pos(cx, top + 206).size(90, 20).tooltip(tip("Opens a box to paste a route code of any length.")).build());
			Button wipeMarks = this.addRenderableWidget(Button.builder(Component.literal("\u0002marks".equals(sure) ? tr("Sure?") : tr("Clear marks")), b -> {   // this route's (clicked twice)
				if ("\u0002marks".equals(sure)) {
					SQUAD_DONE.remove(myHave());
					save();
					sure = null;
				} else sure = "\u0002marks";
				reopen();
			}).pos(cx + 94, top + 206).size(78, 20).tooltip(tip("Removes the ✔ marks of this route (click twice).")).build());
			wipeMarks.active = SQUAD_DONE.containsKey(myHave());
			int pages = Math.max(1, (STOPS.size() + 3) / 4);
			stopPage = Math.max(0, Math.min(stopPage, pages - 1));
			for (int i = 0; i < 4 && stopPage * 4 + i < STOPS.size(); i++) {
				int k = stopPage * 4 + i;
				Button go = this.addRenderableWidget(Button.builder(Component.literal(tr("Go")), b -> {
					next = k;
					shown = true;
					save();
					reopen();
				}).pos(cx + 250, top + 34 + i * 30).size(30, 20).build());
				go.active = k != next;
			}
			if (pages > 1) for (int d = -1; d <= 1; d += 2) {
				int by = d;
				Button turn = this.addRenderableWidget(Button.builder(Component.literal(d < 0 ? "<" : ">"), b -> {
					stopPage += by;
					reopen();
				}).pos(d < 0 ? cx + 176 : cx + 260, top + 206).size(20, 20).build());
				turn.active = d < 0 ? stopPage > 0 : stopPage < pages - 1;
			}
		}

		/** A few words about a structure, from its name (English or French). */
		private static String about(String name) {
			String n = name.toLowerCase(Locale.ROOT);
			String[][] tips = {
				{ "stronghold", "Bring eyes of ender: the End portal room is inside." }, { "fort", "Bring eyes of ender: the End portal room is inside." },
				{ "monument", "Guardians, Mining Fatigue: bring water breathing." },
				{ "ancient", "The Warden: sneak, and keep off the shriekers." }, { "antique", "The Warden: sneak, and keep off the shriekers." },
				{ "trial", "Trial spawners; the vaults open with trial keys." }, { "épreuve", "Trial spawners; the vaults open with trial keys." },
				{ "mansion", "Vindicators and evokers: totems of undying." }, { "manoir", "Vindicators and evokers: totems of undying." },
				{ "outpost", "Pillagers; the captain gives Bad Omen." }, { "avant-poste", "Pillagers; the captain gives Bad Omen." },
				{ "pyramid", "TNT under the blue block: don't step on it." }, { "pyramide", "TNT under the blue block: don't step on it." },
				{ "jungle", "Tripwire arrows; a lever puzzle opens a chest." },
				{ "bastion", "Piglins: wear gold (the brutes attack anyway)." },
				{ "fortress", "Blazes and wither skeletons; nether wart." }, { "forteresse", "Blazes and wither skeletons; nether wart." },
				{ "end ship", "The elytra and a dragon head." }, { "navire", "The elytra and a dragon head." },
				{ "end city", "Shulkers; the ship (elytra) may be close." }, { "cité de l'end", "Shulkers; the ship (elytra) may be close." },
				{ "shipwreck", "Its map chest leads to buried treasure." }, { "épave", "Its map chest leads to buried treasure." },
				{ "treasure", "Dig down: a heart of the sea." }, { "trésor", "Dig down: a heart of the sea." },
				{ "portal", "A gold chest; fix the portal with obsidian." }, { "portail", "A gold chest; fix the portal with obsidian." },
				{ "igloo", "Some hide a basement under the carpet." },
				{ "hut", "A witch, and a black cat." }, { "cabane", "A witch, and a black cat." },
				{ "trail", "Brush the suspicious gravel: sherds." }, { "piste", "Brush the suspicious gravel: sherds." },
				{ "ruin", "Drowned; brush the suspicious sand." },
				{ "village", "Villagers to trade with; the bell is in the middle." } };
			for (String[] t : tips) if (n.contains(t[0])) return tr(t[1]);
			return "";
		}

		/** The keys, and a button doing each one's action. */
		private void keysPage(int cx) {
			for (int i = 0; i < 3; i++) {
				int a = i, y = top + 36 + i * 24;
				buttons[i] = this.addRenderableWidget(Button.builder(label(i), b -> {
					waiting = a;
					refresh();
				}).pos(cx + 106, y).size(90, 20).tooltip(tip("Click, then press a key or a combo (Esc: cancel).")).build());
				this.addRenderableWidget(Button.builder(Component.literal(tr("Clear")), b -> {
					COMBOS[a] = null;
					waiting = -1;
					save();
					refresh();
				}).pos(cx + 198, y).size(40, 20).tooltip(tip("Takes the key off.")).build());
				this.addRenderableWidget(Button.builder(Component.literal(doText(i)), b -> {
					act(a);
					b.setMessage(Component.literal(doText(a)));
				}).pos(cx + 240, y).size(40, 20).tooltip(tip("Does it now, without the key.")).build());
			}
			buttons[3] = this.addRenderableWidget(Button.builder(label(3), b -> {   // the key of Options > Controls that opens this window: the same one
				waiting = 3;
				refresh();
			}).pos(cx + 106, top + 122).size(90, 20).tooltip(tip("One key, the same as in Options > Controls (change one, both change).")).build());
			this.addRenderableWidget(Button.builder(Component.literal(tr("Clear")), b -> {
				guiKey(InputConstants.UNKNOWN);
				waiting = -1;
				refresh();
			}).pos(cx + 198, top + 122).size(40, 20).tooltip(tip("Takes the key off.")).build());
		}

		/** Sets the Controls key that opens this window (one key, no combo). */
		static void guiKey(InputConstants.Key key) {
			keyGui.setKey(key);
			KeyMapping.resetMapping();
			Minecraft.getInstance().options.save();
		}

		/** The stop's mark, what the box shows, and the box's editor. */
		private void displayPage(int cx) {
			String[] dtips = { "What marks the next stop in the world: a beam, a square on the ground, or nothing.", "Shows the stop's number in the box.", "Shows the stop's name in the box.", "Shows how far the stop is, in the box.", "Shows the stop's height (Y) in the box, for the stops that have one." };
			for (int i = 0; i < 5; i++) {
				int t = i;
				this.addRenderableWidget(Button.builder(toggleText(i), b -> {
					if (t == 0) mark = (mark + 1) % 3;
					else SHOW[t - 1] = !SHOW[t - 1];
					b.setMessage(toggleText(t));
					save();
				}).pos(i == 0 ? cx : cx + ((i - 1) % 2) * 144, i == 0 ? top + 28 : top + 74 + ((i - 1) / 2) * 24).size(136, 20).tooltip(tip(dtips[i])).build());
			}
			Button box = this.addRenderableWidget(Button.builder(Component.literal(tr("Edit the box")), b -> Minecraft.getInstance().gui.setScreen(new MoveScreen(this)))
					.pos(cx, top + 144).size(136, 20).tooltip(tip("Moves, resizes and recolours the box, and places the squad message card. Only in a world.")).build());
			box.active = Minecraft.getInstance().player != null;   // the box shows only in a world
			this.addRenderableWidget(new AbstractSliderButton(cx + 144, top + 28, 136, 20, Component.empty(), (arrive - 5) / 45.0) {   // how close counts as there
				{
					updateMessage();
					setTooltip(tip("How close counts as reaching a stop (5 to 50 blocks)."));
				}

				@Override
				protected void updateMessage() {
					setMessage(Component.literal(trf("Arrival: %d blocks", arrive)));
				}

				@Override
				protected void applyValue() {
					int v = 5 + (int) Math.round(value * 45);
					if (v == arrive) return;
					arrive = v;
					save();
				}
			});
		}

		/** Sounds and tips: two columns, Alerts and Squad, then Other; what each does shows when the mouse rests on it. */
		private void soundsPage(int cx) {
			int[] left = { 5, 6, 7 }, right = { 8, 9, 11, 12 };
			for (int k = 0; k < left.length; k++) toggle(left[k], cx, top + 28 + k * 24);
			for (int k = 0; k < right.length; k++) toggle(right[k], cx + 144, top + 28 + k * 24);
			toggle(10, cx, top + 122);
			toggle(13, cx + 144, top + 122);
		}

		private void toggle(int i, int x, int y) {
			Button b = Button.builder(toggleText(i), btn -> {
				if (i == 5) ding = !ding;
				else if (i == 6) closeAlert = !closeAlert;
				else if (i == 7) netherTip = !netherTip;
				else if (i == 8) squadRoutes = !squadRoutes;
				else if (i == 9) squadMarks = !squadMarks;
				else if (i == 10) updateCheck = !updateCheck;
				else if (i == 11) notice = !notice;
				else if (i == 13) noticeSecs = noticeSecs == 3 ? 5 : noticeSecs == 5 ? 10 : 3;
				else msgSound = !msgSound;
				btn.setMessage(toggleText(i));
				save();
			}).pos(x, y).size(136, 20).build();
			String tip = new String[] { "A bell when you reach a stop.", "A message when the stop comes in sight.", "Far from the stop: shows the way through the Nether, which is 8 times shorter.",
					"Shows the routes your squad sends you on the Team page.", "Shows who in your squad reached each stop (Route page).", "Asks Modrinth, once per game, if a newer version is out.",
					"A small card in the screen's corner for each squad message. Place it with Edit the box.", "A pling when a squad message arrives.", "How long a squad message card stays on the screen." }[i <= 9 ? i - 5 : i == 10 ? 5 : i == 11 ? 6 : i == 12 ? 7 : 8];
			b.setTooltip(Tooltip.create(Component.literal(tr(tip))));
			this.addRenderableWidget(b);
		}

		/** Saving the route under a name, and the saved ones (5 a page): Load, Delete (clicked twice). */
		private void routesPage(int cx) {
			EditBox box = new EditBox(this.font, cx, top + 40, 172, 20, Component.literal(tr("Name")));
			box.setMaxLength(64);
			box.setValue(name);
			box.setResponder(v -> name = v);
			this.addRenderableWidget(box);
			Button keep = this.addRenderableWidget(Button.builder(Component.literal(tr("Save")), b -> {
				String n = name.trim();
				if (n.isEmpty()) status = tr("Type a name first");
				else {
					routeName = n;
					SAVED.put(n, routeJson());
					save();
					status = trf("Saved as \"%s\"", n);
					name = "";
				}
				sure = null;
				reopen();
			}).pos(cx + 176, top + 40).size(104, 20).tooltip(tip("Keeps the route you have under this name, with where you are in it.")).build());
			keep.active = !STOPS.isEmpty();
			List<String> names = new ArrayList<>(SAVED.keySet());
			int pages = Math.max(1, (names.size() + 4) / 5);
			savedPage = Math.max(0, Math.min(savedPage, pages - 1));
			for (int i = 0; i < 5 && savedPage * 5 + i < names.size(); i++) {
				String n = names.get(savedPage * 5 + i);
				int ry = top + 84 + i * 22;
				this.addRenderableWidget(Button.builder(Component.literal(tr("Load")), b -> {
					readRoute(SAVED.get(n));
					routeName = n;
					shown = true;
					save();
					status = trf("Loaded \"%s\"", n);
					sure = null;
					reopen();
				}).pos(cx + 92, ry).size(44, 20).tooltip(tip("Loads this saved route.")).build());
				Button send = this.addRenderableWidget(Button.builder(Component.literal(tr("Share")), b -> {
					int sn = shareTo(SAVED.get(n), n, null);
					status = sn < 0 ? shareError(sn) : trf(sn == 1 ? "Sent to %d member" : "Sent to %d members", sn);
					sure = null;
					reopen();
				}).pos(cx + 138, ry).size(44, 20).tooltip(tip("Sends this route to everyone in your squad, by private message.")).build());
				send.active = Minecraft.getInstance().getConnection() != null && !SQUAD.isEmpty();
				if (n.equals(renaming)) {   // its name, in a box to change (Enter or OK: done, Esc: cancel)
					EditBox nb = new EditBox(this.font, cx, ry, 88, 20, Component.literal(tr("New name")));
					nb.setMaxLength(64);
					nb.setValue(newName);
					nb.setResponder(v -> newName = v);
					this.addRenderableWidget(nb);
					this.setFocused(nb);
				}
				this.addRenderableWidget(Button.builder(Component.literal(n.equals(renaming) ? tr("OK") : tr("Rename")), b -> {
					if (n.equals(renaming)) rename();
					else {
						renaming = n;
						newName = n;
					}
					sure = null;
					reopen();
				}).pos(cx + 184, ry).size(48, 20).tooltip(tip("Changes this route's name.")).build());
				this.addRenderableWidget(Button.builder(Component.literal(n.equals(sure) ? tr("Sure?") : tr("Delete")), b -> {
					if (n.equals(sure)) {
						SAVED.remove(n);
						save();
						status = trf("Deleted \"%s\"", n);
						sure = null;
					} else sure = n;
					reopen();
				}).pos(cx + 234, ry).size(46, 20).tooltip(tip("Deletes this saved route (click twice).")).build());
			}
			if (pages > 1) for (int d = -1; d <= 1; d += 2) {
				int by = d;
				Button turn = this.addRenderableWidget(Button.builder(Component.literal(d < 0 ? "<" : ">"), b -> {
					savedPage += by;
					sure = null;
					reopen();
				}).pos(d < 0 ? cx + 176 : cx + 260, top + 206).size(20, 20).build());
				turn.active = d < 0 ? savedPage > 0 : savedPage < pages - 1;
			}
		}

		/** Gives the saved route being renamed its new name (same place in the list). */
		private static void rename() {
			String from = renaming, to = newName.trim();
			renaming = null;
			if (from == null || to.isEmpty() || to.equals(from)) return;
			if (SAVED.containsKey(to)) {
				status = tr("That name is taken");
				return;
			}
			Map<String, JsonObject> kept = new LinkedHashMap<>();
			SAVED.forEach((k2, v) -> kept.put(k2.equals(from) ? to : k2, v));
			SAVED.clear();
			SAVED.putAll(kept);
			if (from.equals(routeName)) routeName = to;
			save();
			status = trf("Renamed to \"%s\"", to);
		}

		private void reopen() {
			Minecraft.getInstance().gui.setScreen(new KeysScreen(parent));
		}

		/** What a key does: 0 the next stop, 1 the one before, 2 show or hide the route. */
		static void act(int i) {
			if (i == 2) shown = !shown;
			else if (!STOPS.isEmpty()) next = Math.max(0, Math.min(STOPS.size(), next + (i == 0 ? 1 : -1)));
			save();
		}

		private static String doText(int i) {
			return tr(i == 0 ? "Next" : i == 1 ? "Back" : shown ? "Hide" : "Show");
		}

		private static Component toggleText(int i) {
			if (i == 13) return Component.literal(tr("Card time: ") + noticeSecs + " s");
			if (i == 11) return noticeToggle();
			if (i == 12) return Component.literal(tr("Message sound") + colon()).append(Component.literal(msgSound ? "ON" : "OFF").withStyle(msgSound ? ChatFormatting.GREEN : ChatFormatting.RED));
			if (i == 10) return Component.literal(tr("Update check: ")).append(Component.literal(updateCheck ? "ON" : "OFF").withStyle(updateCheck ? ChatFormatting.GREEN : ChatFormatting.RED));
			if (i == 0) return Component.literal(tr("Mark: ") + tr(new String[] { "Beam", "Square", "None" }[mark]));
			boolean on = i >= 5 ? (i == 5 ? ding : i == 6 ? closeAlert : i == 7 ? netherTip : i == 8 ? squadRoutes : squadMarks) : SHOW[i - 1];
			String what = tr(new String[] { "", "Number", "Name", "Distance", "Height (Y)", "Ding", "Close alert", "Nether tip", "Squad routes", "Squad marks" }[i]);
			return Component.literal(what + colon()).append(Component.literal(on ? "ON" : "OFF").withStyle(on ? ChatFormatting.GREEN : ChatFormatting.RED));
		}

		private Component label(int i) {
			if (i == 3) {
				InputConstants.Key k = KeyMappingHelper.getBoundKeyOf(keyGui);
				return Component.literal(waiting == 3 ? tr("> press a key <") : k.equals(InputConstants.UNKNOWN) ? tr("Not set") : k.getDisplayName().getString());
			}
			return Component.literal(waiting == i ? tr("> press the keys <") : COMBOS[i] == null ? tr("Not set") : COMBOS[i].text());
		}

		private void refresh() {
			for (int i = 0; i < 4; i++) if (buttons[i] != null) buttons[i].setMessage(label(i));
		}

		@Override
		public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
			int x = this.width / 2, cx = x - 66;
			graphics.fill(x - 222, top - 6, x + 222, top + 232, 0x80000000);   // the panel
			graphics.fill(cx - 7, top, cx - 6, top + 226, 0xFF555555);   // between the sidebar and the page
			if (page == 6) chatUnread = false;
			chatTab.setMessage(Component.literal(chatLabel()));   // a message can come while the window is open
			super.extractRenderState(graphics, mouseX, mouseY, delta);
			graphics.text(this.font, "Base Scout Route", x - 214, top + 2, 0xFFFFFFFF);
			graphics.text(this.font, tr(new String[] { "Route", "Keys", "Display", "Sounds and tips", "Saved routes", "Team", "Squad chat" }[page]), cx, top + 2, 0xFFFFD85A);
			if (page == 0 && detail >= 0 && detail < STOPS.size()) {
				drawStop(graphics, cx);
			} else if (page == 0) {
				Minecraft mc = Minecraft.getInstance();
				boolean here = mc.player != null && inDim(mc);
				graphics.text(this.font, STOPS.isEmpty() ? tr("No route now: paste one from the site.")
						: (routeName == null ? "" : routeName + " · ") + trf("%d stops", STOPS.size()) + " · " + dimName() + (next < STOPS.size() ? " · " + trf("next: %d", next + 1) : " · " + tr("done")), cx, top + 18, 0xFFAAAAAA);
				Map<String, Set<String>> reached = SQUAD_DONE.getOrDefault(myHave(), Map.of());
				for (int i = 0; i < 4 && stopPage * 4 + i < STOPS.size(); i++) {
					int k = stopPage * 4 + i, ry = top + 34 + i * 30;
					Stop st = STOPS.get(k);
					String info = "x " + st.x() + "  z " + st.z() + (st.y() != null ? "  Y " + st.y() : "");
					if (here) info += " · " + away(st, mc);
					int col = k < next ? 0xFF777777 : k == next ? 0xFFFFFF55 : 0xFFFFFFFF;
					String title = (k + 1) + ". " + tr(st.name()) + (k < next ? tr("  (done)") : "");
					String shownTitle = title.length() > 40 ? title.substring(0, 39) + "…" : title;
					graphics.text(this.font, shownTitle, cx, ry, col);
					if (squadMarks) {   // who in the squad reached it
						List<String> who = new ArrayList<>();
						reached.forEach((n2, done) -> {
							if (SQUAD.contains(n2) && done.contains(st.x() + "," + st.z())) who.add(n2);
						});
						if (!who.isEmpty()) {
							int room = 246 - this.font.width(shownTitle) - 6;
							int mx = cx + this.font.width(shownTitle) + 6;
							if (this.font.width("✔ " + String.join(" ", who)) > room) graphics.text(this.font, "✔ " + who.size(), mx, ry, 0xFF55FF55);
							else {
								graphics.text(this.font, "✔ ", mx, ry, 0xFF55FF55);
								mx += this.font.width("✔ ");
								for (String n2 : who) {
									graphics.text(this.font, n2, mx, ry, colorOf(n2));
									mx += this.font.width(n2 + " ");
								}
							}
						}
					}
					graphics.text(this.font, info, cx, ry + 11, k < next ? 0xFF666666 : 0xFFAAAAAA);
				}
				if (next < STOPS.size()) {
					String tip = about(STOPS.get(next).name());
					if (!tip.isEmpty()) graphics.text(this.font, tr("Next:") + " " + tip, cx, top + 158, 0xFF55FFFF);
				}
				int pages = Math.max(1, (STOPS.size() + 3) / 4);
				if (pages > 1) graphics.centeredText(this.font, (stopPage + 1) + "/" + pages, cx + 228, top + 212, 0xFFAAAAAA);
			} else if (page == 1) {
				for (int k = 0; k < 4; k++) {   // the columns' titles (Action, Key, Clear, Try)
					String h = tr(new String[] { "Action", "Key", "Clear", "Try" }[k]);
					graphics.text(this.font, h, new int[] { cx, cx + 151 - this.font.width(h) / 2, cx + 218 - this.font.width(h) / 2, cx + 260 - this.font.width(h) / 2 }[k], top + 20, 0xFFAAAAAA);
				}
				for (int i = 0; i < 3; i++) graphics.text(this.font, tr(new String[] { "Next stop", "Stop before", "Show / hide" }[i]), cx, top + 42 + i * 24, 0xFFFFFFFF);
				heading(graphics, "Window", cx, top + 108, 280);
				graphics.text(this.font, tr("Open this window"), cx, top + 128, 0xFFFFFFFF);
			} else if (page == 2) {
				heading(graphics, "Stops", cx, top + 16, 280);
				heading(graphics, "Box shows", cx, top + 62, 280);
				heading(graphics, "Box", cx, top + 132, 280);
			} else if (page == 3) {
				heading(graphics, "Alerts", cx, top + 16, 136);
				heading(graphics, "Squad", cx + 144, top + 16, 136);
				heading(graphics, "Other", cx, top + 106, 136);
			} else if (page == 5) {
				if (!status.isEmpty()) graphics.text(this.font, status, cx, top + 18, 0xFF55FF55);
				List<String[]> rows = teamRows();
				if (rows.isEmpty()) graphics.text(this.font, tr("Add the friends who have the mod."), cx, top + 68, 0xFFAAAAAA);
				for (int i = 0; i < 5 && teamPage * 5 + i < rows.size(); i++) {
					String[] r = rows.get(teamPage * 5 + i);
					int ry = top + 68 + i * 22;
					if (r[0].equals("invite")) graphics.text(this.font, this.font.width("✉ " + trf("%s invites you", r[1])) > 138 ? "✉ " + r[1] : "✉ " + trf("%s invites you", r[1]), cx, ry, 0xFF55FFFF);
					else if (r[0].equals("route")) {
						String rn = ROUTES_IN.get(r[1])[1], t2 = "✉ " + r[1] + ": " + (rn.isEmpty() ? tr("a route") : rn);
						graphics.text(this.font, t2.length() > 28 ? t2.substring(0, 27) + "…" : t2, cx, ry, 0xFF55FFFF);
					}
					else if (r[0].equals("head") || r[0].equals("squad")) {
						graphics.text(this.font, r[1], cx, ry, 0xFFFFD85A);
						int end = r[0].equals("squad") && (SQUAD.isEmpty() || me().equals(leader)) ? cx + 148 : cx + 280;   // the Auto-share button's room
						if (cx + this.font.width(r[1]) + 6 < end) graphics.fill(cx + this.font.width(r[1]) + 6, ry + 4, end, ry + 5, 0xFF555555);
					} else if (r[0].equals("member")) {   // a squad member: has our route?, the last stop reached
						String who = r[1] + (r[1].equals(leader) ? tr(" (leader)") : "");
						graphics.text(this.font, who, cx + 6, ry, colorOf(r[1]));
						int x2 = cx + 12 + this.font.width(who);
						boolean same = myHave().equals(HAVE.get(r[1]));
						String st = same ? tr("has your route") : tr("other route");
						graphics.text(this.font, st, x2, ry, same ? 0xFF55FF55 : 0xFFAAAAAA);
						String last = LAST.get(r[1]);
						if (last != null) {
							x2 += this.font.width(st) + 6;
							String l = "· " + last;
							int end = me().equals(leader) ? cx + 184 : cx + 228;   // the Share and Kick buttons' room
							while (l.length() > 3 && x2 + this.font.width(l) > end) l = l.substring(0, l.length() - 2) + "…";
							graphics.text(this.font, l, x2, ry, 0xFFAAAAAA);
						}
					} else {
						graphics.text(this.font, r[1], cx + 6, ry, r[0].equals("blocked") ? 0xFFAAAAAA : 0xFFFFFFFF);
						if (INVITED.contains(r[1])) graphics.text(this.font, tr("invited"), cx + 12 + this.font.width(r[1]), ry, 0xFFAAAAAA);
					}
				}
				if (SQUAD.isEmpty()) graphics.text(this.font, tr("Squad: nobody yet. Invite a friend."), cx, top + 182, 0xFFAAAAAA);
				int pages = Math.max(1, (rows.size() + 4) / 5);
				if (pages > 1) graphics.centeredText(this.font, (teamPage + 1) + "/" + pages, cx + 254, top + 186, 0xFFAAAAAA);
			} else if (page == 6) {
				drawChat(graphics, cx);
			} else {
				graphics.text(this.font, STOPS.isEmpty() ? tr("No route now: paste one from the site.")
						: tr("This route:") + " " + trf("%d stops", STOPS.size()) + " · " + dimName() + " · " + trf("stop %d", Math.min(next + 1, STOPS.size())), cx, top + 18, 0xFFAAAAAA);
				graphics.text(this.font, tr("Saved"), cx, top + 70, 0xFFFFFFFF);
				if (!status.isEmpty()) graphics.text(this.font, status, cx + 280 - this.font.width(status), top + 70, 0xFF55FF55);
				List<String> names = new ArrayList<>(SAVED.keySet());
				if (names.isEmpty()) graphics.text(this.font, tr("None yet: name the route, then Save."), cx, top + 90, 0xFFAAAAAA);
				for (int i = 0; i < 5 && savedPage * 5 + i < names.size(); i++) {
					String n = names.get(savedPage * 5 + i), d = SAVED.get(n).get("dim").getAsString();
					String shownName = n.length() > 12 ? n.substring(0, 11) + "…" : n;
					int ry = top + 86 + i * 22;
					if (n.equals(renaming)) continue;   // its box is there
					graphics.text(this.font, shownName, cx, ry, 0xFFFFFF55);
					graphics.text(this.font, SAVED.get(n).getAsJsonArray("stops").size() + " · " + (d.endsWith("the_nether") ? tr("Nether") : d.endsWith("the_end") ? tr("End") : tr("Overworld")),
							cx, ry + 10, 0xFFAAAAAA);
				}
				int pages = Math.max(1, (names.size() + 4) / 5);
				if (pages > 1) graphics.centeredText(this.font, (savedPage + 1) + "/" + pages, cx + 228, top + 212, 0xFFAAAAAA);
			}
			if (Minecraft.getInstance().level != null) {   // the box, sharp, above the window's shade
				box(graphics, false);
				notices(graphics, false);
			}
		}

		@Override
		public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
			if (Minecraft.getInstance().level == null) super.extractBackground(graphics, mouseX, mouseY, delta);   // from the title screen: the usual one
			else graphics.fill(0, 0, this.width, this.height, 0x70000000);   // in a world: a shade, no blur
		}

		@Override
		public boolean keyPressed(KeyEvent event) {
			if (waiting < 0 && renaming != null && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_ESCAPE)) {
				if (event.key() == InputConstants.KEY_RETURN) rename();
				else renaming = null;
				reopen();
				return true;
			}
			if (waiting < 0 && page == 6 && event.key() == InputConstants.KEY_RETURN) {
				sendDraft();
				return true;
			}
			if (waiting < 0) return super.keyPressed(event);
			int k = event.key();
			if (k == InputConstants.KEY_ESCAPE) {
				waiting = -1;
				refresh();
				return true;
			}
			if (k == InputConstants.KEY_LCONTROL || k == InputConstants.KEY_RCONTROL || k == InputConstants.KEY_LSHIFT || k == InputConstants.KEY_RSHIFT
					|| k == InputConstants.KEY_LALT || k == InputConstants.KEY_RALT) return true;   // a key held with the others: wait for the main one
			if (waiting == 3) guiKey(InputConstants.getKey(event));
			else COMBOS[waiting] = new Combo(k, event.hasControlDown(), event.hasShiftDown(), event.hasAltDown(), InputConstants.getKey(event).getDisplayName().getString());
			waiting = -1;
			save();
			refresh();
			return true;
		}

		@Override
		public void onClose() {
			status = "";
			sure = null;
			renaming = null;
			Minecraft.getInstance().gui.setScreen(parent);
		}
	}

	static class PasteScreen extends Screen {
		private String text = "";
		private String error = null;

		PasteScreen() {
			super(Component.literal("Base Scout Route"));
		}

		@Override
		protected void init() {
			int w = Math.min(320, this.width - 40), x = (this.width - w) / 2, y = this.height / 2 - 10;
			EditBox input = new EditBox(this.font, x, y, w, 20, Component.literal(tr("Route code")));
			input.setMaxLength(100000);
			input.setValue(text);
			input.setResponder(v -> {
				text = v;
				error = null;
			});
			this.addRenderableWidget(input);
			this.addRenderableWidget(Button.builder(Component.literal(tr("Load the route")), b -> submit()).pos(x, y + 28).size(w / 2 - 2, 20).build());
			this.addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> this.onClose()).pos(x + w / 2 + 2, y + 28).size(w / 2 - 2, 20).build());
			this.setFocused(input);
		}

		@Override
		public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
			super.extractRenderState(graphics, mouseX, mouseY, delta);
			graphics.centeredText(this.font, tr("Paste the route copied on the site (Ctrl+V), then Enter"), this.width / 2, this.height / 2 - 28, 0xFFFFFFFF);
			if (error != null) graphics.centeredText(this.font, error, this.width / 2, this.height / 2 + 46, 0xFFFF5555);
		}

		@Override
		public boolean keyPressed(KeyEvent event) {
			if (event.key() == InputConstants.KEY_RETURN) {
				submit();
				return true;
			}
			return super.keyPressed(event);
		}

		private void submit() {
			error = load(text);
			if (error != null) return;
			Minecraft mc = Minecraft.getInstance();
			if (mc.player != null) mc.player.sendSystemMessage(loaded());
			this.onClose();
		}
	}

	// ---- kept between sessions: config/basescout-route.json ----
	private static void save() {
		if (world != null) WORLDS.put(world, routeJson());   // the route of the server or world played
		JsonObject o = new JsonObject();
		o.addProperty("dim", dim);
		o.addProperty("next", next);
		o.addProperty("shown", shown);
		o.addProperty("hudX", hudX);
		o.addProperty("hudY", hudY);
		o.addProperty("scale", hudScale);
		o.addProperty("color", hudColor);
		o.addProperty("bg", hudBg);
		o.addProperty("notice", notice);
		o.addProperty("msgsound", msgSound);
		o.addProperty("noticesecs", noticeSecs);
		o.addProperty("boxdesign", boxStyle);
		o.addProperty("editpanel", panelRight);
		o.addProperty("pointer", pointer);
		o.addProperty("noticedesign", noticeStyle);
		o.addProperty("noticex", noticeX);
		o.addProperty("noticey", noticeY);
		o.addProperty("noticescale", noticeScale);
		o.addProperty("noticew", noticeW);
		o.addProperty("noticelines", noticeLines);
		o.addProperty("arrive", arrive);
		if (Lang.pick != null) o.addProperty("lang", Lang.pick);   // English or French, when picked in /route gui
		o.addProperty("mark", mark);
		o.addProperty("ding", ding);
		o.addProperty("close", closeAlert);
		o.addProperty("nethertip", netherTip);
		o.addProperty("updates", updateCheck);
		JsonArray fr = new JsonArray();
		FRIENDS.forEach(fr::add);
		o.add("friends", fr);
		o.addProperty("squadroutes", squadRoutes);
		o.addProperty("autoshare", autoShare);
		JsonArray no = new JsonArray();
		BLOCKED.forEach(no::add);
		o.add("blocked", no);
		o.addProperty("squadmarks", squadMarks);
		if (pastWorld != null) {
			JsonObject past = new JsonObject();
			JsonArray who = new JsonArray();
			PAST.forEach(who::add);
			past.addProperty("world", pastWorld);
			past.addProperty("at", pastAt);
			past.add("members", who);
			o.add("lastsquad", past);
		}
		JsonObject marks = new JsonObject();
		SQUAD_DONE.forEach((route, members) -> {
			JsonObject m = new JsonObject();
			members.forEach((who, done) -> {
				JsonArray a = new JsonArray();
				done.forEach(a::add);
				m.add(who, a);
			});
			marks.add(route, m);
		});
		o.add("marks", marks);
		JsonArray show = new JsonArray();
		for (boolean b : SHOW) show.add(b);
		o.add("show", show);
		o.add("stops", stopsJson());
		if (code != null) o.addProperty("code", code);
		JsonObject saved = new JsonObject();
		SAVED.forEach(saved::add);
		o.add("saved", saved);
		JsonObject worlds = new JsonObject();
		WORLDS.forEach(worlds::add);
		o.add("worlds", worlds);
		JsonArray keys = new JsonArray();
		for (Combo c : COMBOS) {
			JsonObject k = new JsonObject();
			if (c != null) {
				k.addProperty("key", c.key());
				k.addProperty("ctrl", c.ctrl());
				k.addProperty("shift", c.shift());
				k.addProperty("alt", c.alt());
				k.addProperty("name", c.name());
			}
			keys.add(k);
		}
		o.add("keys", keys);
		try {
			Files.writeString(FILE, o.toString(), StandardCharsets.UTF_8);
		} catch (IOException ex) {
			LOG.warn("Could not save the route", ex);
		}
	}

	private static JsonArray stopsJson() {
		JsonArray a = new JsonArray();
		for (Stop s : STOPS) {
			JsonArray e = new JsonArray();
			e.add(s.x());
			e.add(s.z());
			e.add(s.name());
			if (s.y() != null) e.add(s.y());
			a.add(e);
		}
		return a;
	}

	/** The route as it is now, to keep under a name. */
	private static JsonObject routeJson() {
		JsonObject o = new JsonObject();
		o.addProperty("dim", dim);
		o.addProperty("next", next);
		if (code != null) o.addProperty("code", code);
		if (routeName != null) o.addProperty("name", routeName);
		o.add("stops", stopsJson());
		return o;
	}

	/** Makes a kept route (the config's own, or a saved one) the route. */
	private static void readRoute(JsonObject o) {
		STOPS.clear();
		for (JsonElement e : o.getAsJsonArray("stops")) {
			JsonArray a = e.getAsJsonArray();
			STOPS.add(new Stop(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsString(), a.size() > 3 ? a.get(3).getAsInt() : null));
		}
		dim = o.get("dim").getAsString();
		next = Math.min(o.get("next").getAsInt(), STOPS.size());
		code = o.has("code") ? o.get("code").getAsString() : null;
		routeName = o.has("name") ? o.get("name").getAsString() : null;
	}

	private static void load() {
		if (!Files.exists(FILE)) return;
		try {
			JsonObject o = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8)).getAsJsonObject();
			if (o.has("hudX") && o.has("hudY")) {   // 1.6.0 and later
				hudX = o.get("hudX").getAsFloat();
				hudY = o.get("hudY").getAsFloat();
			}
			if (o.has("scale")) hudScale = Math.max(0.5f, Math.min(3, o.get("scale").getAsFloat()));   // 1.7.0 and later
			if (o.has("color")) hudColor = o.get("color").getAsInt() & 0xFFFFFF;
			if (o.has("lang")) Lang.pick = o.get("lang").getAsString().equals("fr") ? "fr" : "en";   // 1.31.0 and later
			if (o.has("arrive")) arrive = Math.max(5, Math.min(50, o.get("arrive").getAsInt()));   // 1.28.0 and later
			if (o.has("notice")) notice = o.get("notice").getAsBoolean();   // 1.29.2 and later
			if (o.has("editpanel")) panelRight = o.get("editpanel").getAsBoolean();
			if (o.has("boxdesign")) boxStyle = Math.max(0, Math.min(BOX_STYLES.length - 1, o.get("boxdesign").getAsInt()));   // 1.29.9 and later
			if (o.has("pointer")) pointer = Math.max(0, Math.min(POINTERS.length - 1, o.get("pointer").getAsInt()));
			if (o.has("noticesecs")) noticeSecs = o.get("noticesecs").getAsInt() == 3 ? 3 : o.get("noticesecs").getAsInt() == 10 ? 10 : 5;
			if (o.has("msgsound")) msgSound = o.get("msgsound").getAsBoolean();   // 1.29.3 and later
			if (o.has("noticedesign")) noticeStyle = Math.max(0, Math.min(NOTICE_STYLES.length - 1, o.get("noticedesign").getAsInt()));   // 1.29.5 and later (the older "noticestyle" had other numbers)
			if (o.has("noticex") && o.has("noticey")) {
				noticeX = o.get("noticex").getAsFloat();
				noticeY = o.get("noticey").getAsFloat();
			}
			if (o.has("noticescale")) noticeScale = Math.max(0.5f, Math.min(3, o.get("noticescale").getAsFloat()));
			if (o.has("noticew")) noticeW = Math.max(90, Math.min(300, o.get("noticew").getAsInt()));
			if (o.has("noticelines")) noticeLines = Math.max(1, Math.min(8, o.get("noticelines").getAsInt()));
			if (o.has("bg")) hudBg = Math.max(0, Math.min(255, o.get("bg").getAsInt()));   // 1.25.0 and later
			if (o.has("ding")) ding = o.get("ding").getAsBoolean();   // 1.19.0 and later
			if (o.has("close")) closeAlert = o.get("close").getAsBoolean();
			if (o.has("nethertip")) netherTip = o.get("nethertip").getAsBoolean();
			if (o.has("updates")) updateCheck = o.get("updates").getAsBoolean();   // 1.27.0 and later
			if (o.has("friends")) for (JsonElement e : o.getAsJsonArray("friends")) FRIENDS.add(e.getAsString());   // 1.22.0 and later
			if (o.has("squadroutes")) squadRoutes = o.get("squadroutes").getAsBoolean();
			if (o.has("autoshare")) autoShare = o.get("autoshare").getAsBoolean();   // 1.26.0 and later
			if (o.has("blocked")) for (JsonElement e : o.getAsJsonArray("blocked")) BLOCKED.add(e.getAsString());
			if (o.has("squadmarks")) squadMarks = o.get("squadmarks").getAsBoolean();
			if (o.has("lastsquad")) {
				JsonObject past = o.getAsJsonObject("lastsquad");
				pastWorld = past.get("world").getAsString();
				pastAt = past.get("at").getAsLong();
				for (JsonElement e : past.getAsJsonArray("members")) PAST.add(e.getAsString());
			}
			if (o.has("marks")) for (Map.Entry<String, JsonElement> route : o.getAsJsonObject("marks").entrySet())   // 1.25.0 and later
				for (Map.Entry<String, JsonElement> who : route.getValue().getAsJsonObject().entrySet())
					for (JsonElement e : who.getValue().getAsJsonArray())
						SQUAD_DONE.computeIfAbsent(route.getKey(), k -> new LinkedHashMap<>()).computeIfAbsent(who.getKey(), k -> new LinkedHashSet<>()).add(e.getAsString());
			if (o.has("mark")) mark = Math.floorMod(o.get("mark").getAsInt(), 3);   // 1.16.0 and later
			else if (o.has("beam") && !o.get("beam").getAsBoolean()) mark = 2;   // 1.14.0, 1.15.x: the beam turned off
			if (o.has("show")) for (int i = 0; i < Math.min(4, o.getAsJsonArray("show").size()); i++) SHOW[i] = o.getAsJsonArray("show").get(i).getAsBoolean();
			if (o.has("worlds")) for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("worlds").entrySet()) WORLDS.put(e.getKey(), e.getValue().getAsJsonObject());   // 1.15.0 and later
			if (o.has("saved")) for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("saved").entrySet()) SAVED.put(e.getKey(), e.getValue().getAsJsonObject());   // 1.9.0 and later
			if (o.has("keys")) {   // 1.10.0 and later
				JsonArray keys = o.getAsJsonArray("keys");
				for (int i = 0; i < Math.min(3, keys.size()); i++) {
					JsonObject k = keys.get(i).getAsJsonObject();
					if (k.has("key")) COMBOS[i] = new Combo(k.get("key").getAsInt(), k.get("ctrl").getAsBoolean(), k.get("shift").getAsBoolean(), k.get("alt").getAsBoolean(), k.get("name").getAsString());
				}
			}
			readRoute(o);
			shown = o.get("shown").getAsBoolean();
		} catch (IOException | RuntimeException ex) {
			LOG.warn("Could not read the saved route", ex);
			STOPS.clear();
			next = 0;
		}
	}
}
