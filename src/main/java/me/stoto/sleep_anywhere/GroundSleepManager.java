package me.stoto.sleep_anywhere;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side "sleep on the ground" state. This does not use vanilla bed sleeping,
 * so the spawn point is never touched.
 */
public final class GroundSleepManager {
	private static final Map<UUID, Session> SESSIONS = new HashMap<>();
	private static final double MOVE_TOLERANCE_SQR = 0.04;

	private static final class Session {
		final Vec3 startPos;
		float lastHealth;
		int ticks;
		boolean asleep;

		Session(Vec3 startPos, float health) {
			this.startPos = startPos;
			this.lastHealth = health;
		}
	}

	private GroundSleepManager() {
	}

	public static void clear() {
		SESSIONS.clear();
	}

	/** Handles the key press: cancels an active session or tries to start one. */
	public static void toggle(ServerPlayer player) {
		if (SESSIONS.remove(player.getUUID()) != null) {
			message(player, "cancelled");
			return;
		}

		if (player.isSleeping() || player.isSpectator() || !player.isAlive()) {
			return;
		}

		String problem = startProblem(player);
		if (problem != null) {
			message(player, problem);
			return;
		}

		SESSIONS.put(player.getUUID(), new Session(player.position(), player.getHealth()));

		int delay = SleepAnywhereConfig.get().groundSleepDelayTicks;
		player.sendSystemMessage(Component.translatable("message.sleep_anywhere.falling_asleep", (delay + 19) / 20), true);
	}

	public static void tick(MinecraftServer server) {
		if (SESSIONS.isEmpty()) {
			return;
		}

		SleepAnywhereConfig config = SleepAnywhereConfig.get();

		Iterator<Map.Entry<UUID, Session>> it = SESSIONS.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<UUID, Session> entry = it.next();
			ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
			if (player == null || !player.isAlive()) {
				it.remove();
				continue;
			}

			Session session = entry.getValue();
			String interruption = interruption(player, session, config);
			if (interruption != null) {
				it.remove();
				if (!interruption.isEmpty()) {
					message(player, interruption);
				}
				continue;
			}

			session.ticks++;
			if (!session.asleep && session.ticks >= config.groundSleepDelayTicks) {
				session.asleep = true;
				message(player, "asleep");
			}
		}

		trySkipNight(server, config);
	}

	/** Returns a message key if the player cannot start sleeping, otherwise null. */
	private static String startProblem(ServerPlayer player) {
		SleepAnywhereConfig config = SleepAnywhereConfig.get();
		Level level = player.level();

		if (!config.groundSleepEnabled) {
			return "disabled";
		}
		if (!Level.OVERWORLD.equals(level.dimension())) {
			return "wrong_dimension";
		}
		if (!level.isDarkOutside()) {
			return "daytime";
		}
		if (!standingOnGround(player)) {
			return "not_on_ground";
		}
		if (config.checkMonsters && monstersNearby(player, config.monsterRadius)) {
			return "monsters";
		}
		return null;
	}

	/** Returns a message key (or "" for a silent stop) if the session must end, otherwise null. */
	private static String interruption(ServerPlayer player, Session session, SleepAnywhereConfig config) {
		if (!config.groundSleepEnabled) {
			return "disabled";
		}
		if (player.isSleeping() || player.isSpectator()) {
			return "";
		}
		if (!Level.OVERWORLD.equals(player.level().dimension())) {
			return "wrong_dimension";
		}
		if (!player.level().isDarkOutside()) {
			return "morning";
		}
		if (!standingOnGround(player) || player.position().distanceToSqr(session.startPos) > MOVE_TOLERANCE_SQR) {
			return "moved";
		}

		float health = player.getHealth();
		if (health < session.lastHealth) {
			return "damaged";
		}
		session.lastHealth = health;

		if (config.checkMonsters && player.tickCount % 10 == 0 && monstersNearby(player, config.monsterRadius)) {
			return "monsters";
		}
		return null;
	}

	private static boolean standingOnGround(Player player) {
		return player.onGround()
				&& !player.isInWater()
				&& !player.isInLava()
				&& !player.isPassenger()
				&& !player.isFallFlying();
	}

	private static boolean monstersNearby(Player player, double radius) {
		if (radius <= 0.0) {
			return false;
		}
		double radiusSqr = radius * radius;
		AABB box = player.getBoundingBox().inflate(radius);
		return !player.level()
				.getEntitiesOfClass(Monster.class, box, monster -> monster.isAlive() && monster.distanceToSqr(player) <= radiusSqr)
				.isEmpty();
	}

	/** Skips the night once enough players (ground or bed) are asleep. */
	private static void trySkipNight(MinecraftServer server, SleepAnywhereConfig config) {
		ServerLevel overworld = server.overworld();

		int eligible = 0;
		int sleeping = 0;
		int groundSleeping = 0;
		for (Player player : overworld.players()) {
			if (player.isSpectator()) {
				continue;
			}
			eligible++;
			Session session = SESSIONS.get(player.getUUID());
			if (session != null && session.asleep) {
				sleeping++;
				groundSleeping++;
			} else if (player.isSleepingLongEnough()) {
				sleeping++;
			}
		}

		if (groundSleeping == 0) {
			return;
		}
		if (config.requireAllPlayersSleeping && sleeping < eligible) {
			return;
		}

		for (Map.Entry<UUID, Session> entry : SESSIONS.entrySet()) {
			ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
			if (player != null) {
				message(player, "morning");
			}
		}
		SESSIONS.clear();

		var commands = server.getCommands();
		var source = server.createCommandSourceStack().withSuppressedOutput();
		commands.performPrefixedCommand(source, "time set day");
		if (overworld.isRaining() || overworld.isThundering()) {
			commands.performPrefixedCommand(source, "weather clear");
		}
	}

	private static void message(ServerPlayer player, String key) {
		player.sendSystemMessage(Component.translatable("message.sleep_anywhere." + key), true);
	}
}
