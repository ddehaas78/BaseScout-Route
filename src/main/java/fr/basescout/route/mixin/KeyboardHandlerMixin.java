package fr.basescout.route.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;

import fr.basescout.route.BaseScoutRoute;

/** Every key of the keyboard goes by BaseScoutRoute.onKey first: one of the route's keys (or combos) is used there, and not by the game. */
@Mixin(KeyboardHandler.class)
abstract class KeyboardHandlerMixin {
	@Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
	private void basescoutRoute$keyPress(long handle, int action, KeyEvent event, CallbackInfo ci) {
		if (BaseScoutRoute.onKey(action, event)) ci.cancel();
	}
}
