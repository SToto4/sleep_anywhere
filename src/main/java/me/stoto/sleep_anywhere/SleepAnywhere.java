package me.stoto.sleep_anywhere;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SleepAnywhere implements ModInitializer {
	public static final String MOD_ID = "sleep_anywhere";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}

	@Override
	public void onInitialize() {
		SleepAnywhereConfig.load();

		PayloadTypeRegistry.serverboundPlay().register(SleepRequestPayload.TYPE, SleepRequestPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SleepRequestPayload.TYPE,
				(payload, context) -> GroundSleepManager.toggle(context.player()));

		ServerTickEvents.END_SERVER_TICK.register(GroundSleepManager::tick);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> GroundSleepManager.clear());
	}
}
