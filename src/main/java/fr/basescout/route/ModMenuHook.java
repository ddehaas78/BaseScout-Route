package fr.basescout.route;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** Mod Menu (21.0.0 and later): the mod's config button opens its settings window (the same as /route gui). */
public class ModMenuHook implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return BaseScoutRoute.KeysScreen::new;
	}
}
