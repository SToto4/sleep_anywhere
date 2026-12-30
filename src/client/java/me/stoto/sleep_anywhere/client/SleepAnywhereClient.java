package me.stoto.sleep_anywhere.client;

import com.mojang.blaze3d.platform.InputConstants;
import me.stoto.sleep_anywhere.SleepAnywhere;
import me.stoto.sleep_anywhere.SleepRequestPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;

public class SleepAnywhereClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(SleepAnywhere.id("sleep"));

		KeyMapping sleepKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.sleep_anywhere.sleep",
				InputConstants.Type.KEYBOARD,
				InputConstants.KEY_Z,
				category
		));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (sleepKey.consumeClick()) {
				if (client.player != null && ClientPlayNetworking.canSend(SleepRequestPayload.TYPE)) {
					ClientPlayNetworking.send(new SleepRequestPayload());
				}
			}
		});
	}
}
