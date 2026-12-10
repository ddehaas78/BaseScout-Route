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
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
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
 * the chat; a route too long for it is copied as BSR1: then base64 of {"dim": 0 | -1 | 1, "stops": [[x, z, name], ...]}:
 * /route paste alone opens a window to paste it in (no length limit there). The next stop shows at
 * the top of the screen with an arrow turned towards it, its distance and how much to turn, and reaching it (10 blocks)
 * moves on to the one after. Client side only: nothing is sent to the server.
 */
public class BaseScoutRoute implements ClientModInitializer {
	private static final Logger LOG = LoggerFactory.getLogger("basescout_route");
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("basescout-route.json");
	private static final double ARRIVE = 10;   // blocks from a stop that count as reaching it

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
	private static boolean openWindow = false;   // /route paste alone: the window opens on the next tick (the chat closes first)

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
		src.sendFeedback(Component.literal("Base Scout Route: on the site, press Mod in the Route panel, then in the chat Ctrl+V and Enter "
				+ "(a long route: /route paste, then paste it in the window).\n"
				+ "/route next, /route back: skip a stop or go back one · /route list · /route hide, /route show · /route clear"));
		return 1;
	}

	private static int paste(FabricClientCommandSource src, String given) {
		if (given == null) {   // /route paste alone: the window
			openWindow = true;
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
		if (!isRoute(raw)) return "No route here: on the site, press Mod in the Route panel, then paste it.";
		try {
			Route r = parse(raw);
			STOPS.clear();
			STOPS.addAll(r.stops());
			dim = r.dim();
			next = 0;
			shown = true;
			save();
			return null;
		} catch (RuntimeException ex) {
			return "This route code could not be read. Type /route paste alone and paste it in the window (Ctrl+V).";
		}
	}

	private static Component loaded() {
		Stop s = STOPS.get(0);
		return Component.literal("Route loaded: ").withStyle(ChatFormatting.GREEN)
				.append(Component.literal(STOPS.size() + " stops in the " + dimName() + ". First: ").withStyle(ChatFormatting.GRAY))
				.append(Component.literal(s.name()).withStyle(ChatFormatting.YELLOW))
				.append(Component.literal("  " + s.x() + ", " + s.z()).withStyle(ChatFormatting.AQUA));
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
		long total = 0;
		for (int i = 1; i < STOPS.size(); i++) total += leg(i);
		MutableComponent m = Component.literal("Route").withStyle(ChatFormatting.GOLD)
				.append(Component.literal(" · " + dimName() + " · " + STOPS.size() + " stops · " + total + " blocks").withStyle(ChatFormatting.GRAY));
		Minecraft mc = Minecraft.getInstance();
		for (int i = 0; i < STOPS.size(); i++) {
			Stop s = STOPS.get(i);
			m.append(Component.literal("\n"));
			if (i < next) {   // done
				m.append(Component.literal(" ✔ " + (i + 1) + ". " + s.name() + "  " + s.x() + ", " + s.z()).withStyle(ChatFormatting.DARK_GRAY));
				continue;
			}
			boolean here = i == next;
			m.append(Component.literal(here ? " ➜ " : "    ").withStyle(ChatFormatting.YELLOW))
					.append(Component.literal((i + 1) + ". ").withStyle(ChatFormatting.GRAY))
					.append(Component.literal(s.name()).withStyle(here ? ChatFormatting.YELLOW : ChatFormatting.WHITE))
					.append(Component.literal("  " + s.x() + ", " + s.z()).withStyle(ChatFormatting.AQUA));
			String extra = here && mc.player != null
					? "  · " + Math.round(Math.hypot(s.x() + 0.5 - mc.player.getX(), s.z() + 0.5 - mc.player.getZ())) + " blocks away"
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

	/** Reaching the stop (10 blocks) moves on to the next one. */
	private static void tick(Minecraft mc) {
		if (openWindow) {
			openWindow = false;
			mc.gui.setScreen(new PasteScreen());
		}
		if (!shown || mc.player == null || mc.level == null || next >= STOPS.size() || !inDim(mc)) return;
		Stop s = STOPS.get(next);
		double px = mc.player.getX(), pz = mc.player.getZ(), dx = s.x() + 0.5 - px, dz = s.z() + 0.5 - pz, d = Math.hypot(dx, dz);
		if (d < ARRIVE) {
			next++;
			save();
			MutableComponent msg = Component.literal("✔ Reached ").withStyle(ChatFormatting.GREEN).append(Component.literal(s.name()).withStyle(ChatFormatting.WHITE));
			mc.player.sendSystemMessage(next < STOPS.size()
					? msg.append(Component.literal(". Next: ").withStyle(ChatFormatting.GRAY)).append(Component.literal(STOPS.get(next).name()).withStyle(ChatFormatting.YELLOW))
					: msg.append(Component.literal(". Route done!").withStyle(ChatFormatting.GOLD)));
			return;
		}
	}

	/** Top of the screen: an arrow turned towards the stop (as you face), its number, name, distance and how much to turn. */
	private static void hud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft mc = Minecraft.getInstance();
		if (!shown || STOPS.isEmpty() || mc.player == null || mc.level == null) return;
		String text;
		double rel = Double.NaN;   // degrees to turn, positive: to the right
		if (next >= STOPS.size()) {
			text = "Route done (" + STOPS.size() + " stops)";
		} else if (!inDim(mc)) {
			text = "Route: go to the " + dimName();
		} else {
			Stop s = STOPS.get(next);
			double dx = s.x() + 0.5 - mc.player.getX(), dz = s.z() + 0.5 - mc.player.getZ();
			rel = Math.toDegrees(Math.atan2(-dx, dz)) - mc.player.getYRot();   // Minecraft's yaw: 0 = south, 90 = west
			rel = ((rel % 360) + 540) % 360 - 180;
			long a = Math.round(Math.abs(rel));
			String turn = a < 5 ? "ahead" : a > 175 ? "behind you" : a + "° " + (rel > 0 ? "right" : "left");
			text = (next + 1) + "/" + STOPS.size() + "  " + s.name() + " · " + Math.round(Math.hypot(dx, dz)) + " blocks · " + turn;
		}
		boolean nav = !Double.isNaN(rel);
		int icon = nav ? 26 : 0, w = mc.font.width(text) + icon, x = (graphics.guiWidth() - w) / 2;
		if (nav) {
			graphics.fill(x - 4, 2, x + w + 4, 28, 0x90000000);
			arrow(graphics, x + 11, 14, (float) Math.toRadians(rel));
			graphics.text(mc.font, text, x + icon, 11, 0xFFFFFF55);
		} else {
			graphics.fill(x - 4, 1, x + w + 4, 15, 0x90000000);
			graphics.text(mc.font, text, x, 4, 0xFFFFFF55);
		}
	}

	// the arrow's colours: outline, thickness, top, its light edge, its darker edge
	private static final int OUT = 0xFF1E5A12, SIDE = 0xFF3F8F1F, FACE = 0xFFC8E61A, LIGHT = 0xFFF0FA8C, SHADE = 0xFF8DBE14;

	/** A raised arrow pointing up, turned by the angle (radians, positive: clockwise): its thickness shows under it. */
	private static void arrow(GuiGraphicsExtractor graphics, int cx, int cy, float angle) {
		shape(graphics, cx + 1, cy + 2, angle, 1, OUT);   // the thickness, under it and to the right on screen
		shape(graphics, cx + 1, cy + 2, angle, 0, SIDE);
		shape(graphics, cx, cy, angle, 1, OUT);           // the top
		shape(graphics, cx, cy, angle, 0, FACE);
		graphics.pose().pushMatrix();
		graphics.pose().translate(cx, cy);
		graphics.pose().rotate(angle);
		for (int i = 1; i < 6; i++) {
			graphics.fill(-i, -8 + i, -i + 1, -7 + i, LIGHT);   // the head's left edge, lit
			graphics.fill(i, -8 + i, i + 1, -7 + i, SHADE);     // its right edge, darker
		}
		graphics.fill(-2, -2, -1, 8, LIGHT);
		graphics.fill(2, -2, 3, 8, SHADE);
		graphics.pose().popMatrix();
	}

	/** The arrow's outline pointing up (grown by o on every side), turned by the angle around (cx, cy). */
	private static void shape(GuiGraphicsExtractor graphics, int cx, int cy, float angle, int o, int color) {
		graphics.pose().pushMatrix();
		graphics.pose().translate(cx, cy);
		graphics.pose().rotate(angle);
		for (int i = 0; i < 6; i++) graphics.fill(-i - o, -8 + i - o, i + 1 + o, -7 + i + o, color);   // the head: 1 to 11 wide
		graphics.fill(-2 - o, -2 - o, 3 + o, 8 + o, color);   // the shaft: 5 wide
		graphics.pose().popMatrix();
	}

	/** /route paste alone: a box to paste a code of any length in (the chat stops at 256 characters). */
	static class PasteScreen extends Screen {
		private String text = "";
		private String error = null;

		PasteScreen() {
			super(Component.literal("Base Scout Route"));
		}

		@Override
		protected void init() {
			int w = Math.min(320, this.width - 40), x = (this.width - w) / 2, y = this.height / 2 - 10;
			EditBox input = new EditBox(this.font, x, y, w, 20, Component.literal("Route code"));
			input.setMaxLength(100000);
			input.setValue(text);
			input.setResponder(v -> {
				text = v;
				error = null;
			});
			this.addRenderableWidget(input);
			this.addRenderableWidget(Button.builder(Component.literal("Load the route"), b -> submit()).pos(x, y + 28).size(w / 2 - 2, 20).build());
			this.addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> this.onClose()).pos(x + w / 2 + 2, y + 28).size(w / 2 - 2, 20).build());
			this.setFocused(input);
		}

		@Override
		public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
			super.extractRenderState(graphics, mouseX, mouseY, delta);
			graphics.centeredText(this.font, "Paste the route copied on the site (Ctrl+V), then Enter", this.width / 2, this.height / 2 - 28, 0xFFFFFFFF);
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
