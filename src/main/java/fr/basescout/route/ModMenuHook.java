package fr.basescout.route;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;

/** Mod Menu (21.0.0 and later): the mod's config button opens the game's Key Binds, where the route's keys are (at the bottom, under Base Scout Route). */
public class ModMenuHook implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return parent -> new KeyBindsScreen(parent, Minecraft.getInstance().options);
	}
}
