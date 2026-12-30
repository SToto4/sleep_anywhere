package me.stoto.sleep_anywhere;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Client to server: the player pressed the sleep key (start or cancel ground sleeping). */
public record SleepRequestPayload() implements CustomPacketPayload {
	public static final CustomPacketPayload.Type<SleepRequestPayload> TYPE =
			new CustomPacketPayload.Type<>(SleepAnywhere.id("sleep_request"));

	public static final StreamCodec<RegistryFriendlyByteBuf, SleepRequestPayload> CODEC =
			StreamCodec.unit(new SleepRequestPayload());

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
