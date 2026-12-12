package fr.basescout.route;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** Mod Menu (21.0.0 and later): the mod's config button opens its keys window (the same as /route keys). */
public class ModMenuHook implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return BaseScoutRoute.KeysScreen::new;
	}
}
