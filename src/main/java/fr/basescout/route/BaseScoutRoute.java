package fr.basescout.route;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import org.lwjgl.sdl.SDLClipboard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;

/**
 * A route planned on the Base Scout site, in game. The site's Mod button copies the command /route paste B2o:x,z,key;...
 * (B2, then o / n / e for the dimension, then each stop: x and z in base 36 and the structure's key), short enough for
 * the chat; a route too long for it is copied as BSR1: then base64 of {"dim": 0 | -1 | 1, "stops": [[x, z, name], ...]},
 * which /route paste alone reads from the clipboard (Minecraft 26.3 runs on SDL), or from config/basescout-route.txt. The next stop shows at
 * the top of the screen with an arrow and its distance, a line of particles leads to it, and reaching it (10 blocks)
 * moves on to the one after. Client side only: nothing is sent to the server.
 */
public class BaseScoutRoute implements ClientModInitializer {
	private static final Logger LOG = LoggerFactory.getLogger("basescout_route");
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("basescout-route.json");
	private static final Path CODE_FILE = FabricLoader.getInstance().getConfigDir().resolve("basescout-route.txt");
	private static final double ARRIVE = 10;   // blocks from a stop that count as reaching it
	private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};

	record Stop(int x, int z, String name) {}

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
	private static int ticks = 0;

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
						.then(ClientCommands.literal("clear").executes(c -> clear(c.getSource())))));
		ClientTickEvents.END_CLIENT_TICK.register(BaseScoutRoute::tick);
		HudElementRegistry.attachElementAfter(VanillaHudElements.BOSS_BAR, Identifier.fromNamespaceAndPath("basescout_route", "next_stop"), BaseScoutRoute::hud);
	}

	// ---- commands ----
	private static int help(FabricClientCommandSource src) {
		src.sendFeedback(Component.literal("Base Scout Route: on the site, press Mod in the Route panel, then in the chat Ctrl+V and Enter.\n"
				+ "/route next, /route back: skip a stop or go back one · /route list · /route hide, /route show · /route clear"));
		return 1;
	}

	private static int paste(FabricClientCommandSource src, String given) {
		String raw = given;
		if (raw == null) {   // /route paste alone: the clipboard, else config/basescout-route.txt
			raw = SDLClipboard.SDL_GetClipboardText();
			if (!isRoute(raw) && Files.exists(CODE_FILE)) {
				try { raw = Files.readString(CODE_FILE, StandardCharsets.UTF_8); } catch (IOException ex) { raw = null; }
			}
		}
		if (!isRoute(raw)) {
			src.sendError(Component.literal("No route here: on the site, press Mod in the Route panel, then in the chat Ctrl+V and Enter."));
			return 0;
		}
		try {
			Route r = parse(raw);
			STOPS.clear();
			STOPS.addAll(r.stops());
			dim = r.dim();
			next = 0;
			shown = true;
			save();
			Stop s = r.stops().get(0);
			src.sendFeedback(Component.literal("Route loaded: " + r.stops().size() + " stops in the " + dimName() + ". First: " + s.name() + " (" + s.x() + ", " + s.z() + ")"));
			return 1;
		} catch (RuntimeException ex) {
			src.sendError(Component.literal("This route code could not be read. Copy it again with the site's Mod button."));
			return 0;
		}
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
				list.add(new Stop(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsString()));
			}
			int n = o.has("dim") ? o.get("dim").getAsInt() : 0;
			d = n == -1 ? "n" : n == 1 ? "e" : "o";
		} else {   // short form: B2o:x,z,key;x,z;... (base 36, a point of the map has no key)
			d = t.substring(2, 3);
			for (String part : t.substring(t.indexOf(':') + 1).split(";")) {
				if (part.isBlank()) continue;
				String[] f = part.split(",");
				String key = f.length > 2 ? f[2] : "";
				list.add(new Stop(Integer.parseInt(f[0], 36), Integer.parseInt(f[1], 36), NAMES.getOrDefault(key, key.isEmpty() ? "Point" : key)));
			}
		}
		if (list.isEmpty()) throw new IllegalArgumentException("no stops");
		return new Route(d.equals("n") ? "minecraft:the_nether" : d.equals("e") ? "minecraft:the_end" : "minecraft:overworld", list);
	}

	private static int step(FabricClientCommandSource src, int by) {
		if (STOPS.isEmpty()) return none(src);
		next = Math.max(0, Math.min(STOPS.size(), next + by));
		save();
		src.sendFeedback(Component.literal(next < STOPS.size() ? "Next stop: " + (next + 1) + ". " + STOPS.get(next).name() : "Route done."));
		return 1;
	}

	private static int list(FabricClientCommandSource src) {
		if (STOPS.isEmpty()) return none(src);
		StringBuilder b = new StringBuilder("Route (" + dimName() + "):");
		for (int i = 0; i < STOPS.size(); i++) {
			Stop s = STOPS.get(i);
			b.append('\n').append(i < next ? "✔ " : i == next ? "➜ " : "   ").append(i + 1).append(". ").append(s.name()).append("  ").append(s.x()).append(", ").append(s.z());
		}
		src.sendFeedback(Component.literal(b.toString()));
		return 1;
	}

	private static int show(FabricClientCommandSource src, boolean on) {
		shown = on;
		save();
		src.sendFeedback(Component.literal(on ? "Route shown." : "Route hidden (/route show to bring it back)."));
		return 1;
	}

	private static int clear(FabricClientCommandSource src) {
		STOPS.clear();
		next = 0;
		save();
		src.sendFeedback(Component.literal("Route cleared."));
		return 1;
	}

	private static int none(FabricClientCommandSource src) {
		src.sendError(Component.literal("No route yet: on the site, press Mod in the Route panel, then in the chat Ctrl+V and Enter."));
		return 0;
	}

	// ---- in game ----
	private static boolean inDim(Minecraft mc) {
		return mc.level.dimension().identifier().toString().equals(dim);
	}

	private static String dimName() {
		return dim.endsWith("the_nether") ? "Nether" : dim.endsWith("the_end") ? "End" : "Overworld";
	}

	/** Reaching the stop moves on to the next one; every quarter second, particles from the player towards it. */
	private static void tick(Minecraft mc) {
		if (!shown || mc.player == null || mc.level == null || next >= STOPS.size() || !inDim(mc)) return;
		Stop s = STOPS.get(next);
		double px = mc.player.getX(), pz = mc.player.getZ(), dx = s.x() + 0.5 - px, dz = s.z() + 0.5 - pz, d = Math.hypot(dx, dz);
		if (d < ARRIVE) {
			next++;
			save();
			mc.player.sendSystemMessage(Component.literal(next < STOPS.size()
					? "Reached " + s.name() + ". Next: " + STOPS.get(next).name()
					: "Reached " + s.name() + ". Route done!"));
			return;
		}
		if (++ticks % 5 != 0) return;
		double ux = dx / d, uz = dz / d, y = mc.player.getY() + 1.2;
		for (double i = 2; i <= Math.min(30, d); i += 1.5) {
			mc.level.addParticle(ParticleTypes.END_ROD, px + ux * i, y, pz + uz * i, 0, 0, 0);
		}
	}

	/** Top of the screen: an arrow towards the stop (as you face), its number, name and distance. */
	private static void hud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft mc = Minecraft.getInstance();
		if (!shown || STOPS.isEmpty() || mc.player == null || mc.level == null) return;
		String text;
		if (next >= STOPS.size()) {
			text = "Route done (" + STOPS.size() + " stops)";
		} else if (!inDim(mc)) {
			text = "Route: go to the " + dimName();
		} else {
			Stop s = STOPS.get(next);
			double dx = s.x() + 0.5 - mc.player.getX(), dz = s.z() + 0.5 - mc.player.getZ();
			double rel = Math.toDegrees(Math.atan2(-dx, dz)) - mc.player.getYRot();   // Minecraft's yaw: 0 = south, 90 = west
			rel = ((rel % 360) + 540) % 360 - 180;   // -180..180, positive: to the right
			String arrow = ARROWS[Math.floorMod(Math.round(rel / 45), 8)];
			text = arrow + " " + (next + 1) + "/" + STOPS.size() + "  " + s.name() + " · " + Math.round(Math.hypot(dx, dz)) + " blocks";
		}
		int w = mc.font.width(text), x = (graphics.guiWidth() - w) / 2, y = 4;
		graphics.fill(x - 4, y - 3, x + w + 4, y + 11, 0x90000000);
		graphics.text(mc.font, text, x, y, 0xFFFFFF55);
	}

	// ---- kept between sessions: config/basescout-route.json ----
	private static void save() {
		JsonObject o = new JsonObject();
		o.addProperty("dim", dim);
		o.addProperty("next", next);
		o.addProperty("shown", shown);
		JsonArray a = new JsonArray();
		for (Stop s : STOPS) {
			JsonArray e = new JsonArray();
			e.add(s.x());
			e.add(s.z());
			e.add(s.name());
			a.add(e);
		}
		o.add("stops", a);
		try {
			Files.writeString(FILE, o.toString(), StandardCharsets.UTF_8);
		} catch (IOException ex) {
			LOG.warn("Could not save the route", ex);
		}
	}

	private static void load() {
		if (!Files.exists(FILE)) return;
		try {
			JsonObject o = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8)).getAsJsonObject();
			for (JsonElement e : o.getAsJsonArray("stops")) {
				JsonArray a = e.getAsJsonArray();
				STOPS.add(new Stop(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsString()));
			}
			dim = o.get("dim").getAsString();
			next = Math.min(o.get("next").getAsInt(), STOPS.size());
			shown = o.get("shown").getAsBoolean();
		} catch (IOException | RuntimeException ex) {
			LOG.warn("Could not read the saved route", ex);
			STOPS.clear();
			next = 0;
		}
	}
}
