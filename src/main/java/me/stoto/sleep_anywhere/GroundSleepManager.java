package me.stoto.sleep_anywhere;

import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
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
			resetPose(player);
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

		Player.BedSleepingProblem blocked = externalProblem(player);
		if (blocked != null) {
			sendBlocked(player, blocked);
			return;
		}

		SESSIONS.put(player.getUUID(), new Session(player.position(), player.getHealth()));
		player.setPose(Pose.SLEEPING);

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
			if (player == null) {
				it.remove();
				continue;
			}
			if (!player.isAlive()) {
				it.remove();
				resetPose(player);
				continue;
			}

			Session session = entry.getValue();
			String interruption = interruption(player, session, config);
			if (interruption != null) {
				it.remove();
				resetPose(player);
				if (!interruption.isEmpty()) {
					message(player, interruption);
				}
				continue;
			}

			session.ticks++;
			if (!session.asleep && session.ticks >= config.groundSleepDelayTicks) {
				// Last check before the player actually falls asleep.
				Player.BedSleepingProblem blocked = externalProblem(player);
				if (blocked != null) {
					it.remove();
					resetPose(player);
					sendBlocked(player, blocked);
					continue;
				}
				session.asleep = true;
				message(player, "asleep");
			}

			if (player.getPose() != Pose.SLEEPING) {
				player.setPose(Pose.SLEEPING);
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
				resetPose(player);
				message(player, "morning");
			}
		}
		SESSIONS.clear();

		skipToNextMorning(server, overworld, config);

		if (overworld.isRaining() || overworld.isThundering()) {
			var source = server.createCommandSourceStack().withSuppressedOutput();
			server.getCommands().performPrefixedCommand(source, "weather clear");
		}
	}

	/**
	 * Moves the Overworld clock forward to the start of the next day. The time only ever increases,
	 * so the day counter and moon phase stay consistent. Block entities are optionally simulated first.
	 */
	private static void skipToNextMorning(MinecraftServer server, ServerLevel overworld, SleepAnywhereConfig config) {
		var defaultClock = overworld.dimensionType().defaultClock();
		if (defaultClock.isEmpty()) {
			SleepAnywhere.LOGGER.warn("The Overworld has no default world clock, cannot skip the night");
			return;
		}

		var clock = defaultClock.get();
		var clockManager = overworld.clockManager();

		long dayTime = clockManager.getInstance(clock).totalTicks();
		long ticksToMorning = 24000L - (dayTime % 24000L);

		NightSimulator.Result simulation = NightSimulator.Result.NOTHING;
		if (config.advanceTimeTicks) {
			simulation = NightSimulator.simulate(server, overworld, (int) Math.min(ticksToMorning, config.maxSimulatedTicksPerSleep));
		}

		clockManager.addTicks(clock, (int) ticksToMorning);

		if (simulation.limited()) {
			notifySimulationLimited(overworld, simulation);
		}
	}

	/** Tells the Overworld players (action bar) that the simulation of machines was cut short. */
	private static void notifySimulationLimited(ServerLevel overworld, NightSimulator.Result result) {
		Component message = result.timedOut()
				? Component.translatable("message.sleep_anywhere.simulation_time_limit",
						result.ticksDone(), result.ticksRequested())
				: Component.translatable("message.sleep_anywhere.simulation_count_limit",
						result.simulated(), result.found());
		for (ServerPlayer player : overworld.players()) {
			player.sendSystemMessage(message, true);
		}
	}

	/**
	 * Asks other mods (via Fabric API) whether the player may sleep at their position.
	 * Returns the reason if sleeping is denied, otherwise null.
	 */
	private static Player.BedSleepingProblem externalProblem(ServerPlayer player) {
		return EntitySleepEvents.ALLOW_SLEEPING.invoker().allowSleep(player, player.blockPosition());
	}

	private static void sendBlocked(ServerPlayer player, Player.BedSleepingProblem problem) {
		Component reason = problem.message();
		player.sendSystemMessage(reason != null ? reason : Component.translatable("message.sleep_anywhere.not_allowed"), true);
	}

	private static void resetPose(ServerPlayer player) {
		if (player.getPose() == Pose.SLEEPING && !player.isSleeping()) {
			player.setPose(Pose.STANDING);
		}
	}

	private static void message(ServerPlayer player, String key) {
		player.sendSystemMessage(Component.translatable("message.sleep_anywhere." + key), true);
	}
}
