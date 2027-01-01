package me.stoto.sleep_anywhere;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * Runs the regular block entity tickers (furnaces, brewing stands, modded barrels, ...)
 * extra times, so they progress while the night is skipped.
 * <p>
 * Only block entities within {@code simulationRadiusBlocks} (horizontally) of a player are simulated, at most
 * {@code maxSimulatedBlockEntities} of them (the ones nearest to a player first), and never for longer than
 * {@link #TIME_BUDGET_NANOS}.
 */
public final class NightSimulator {
	/** Hard wall-clock limit, so a huge base can never freeze the server. */
	private static final long TIME_BUDGET_NANOS = 3_000_000_000L;

	/** The wall-clock limit is checked after this many block entity ticks inside a pass. */
	private static final int TIME_CHECK_INTERVAL = 16;

	/**
	 * Block entities with side effects that make no sense to repeat (mob spawning, effects, ...), and ones whose
	 * ticker only drives a visual animation (chest / barrel / shulker lids, the enchanting table book).
	 */
	private static final Set<String> SKIPPED = Set.of(
			"SpawnerBlockEntity",
			"TrialSpawnerBlockEntity",
			"VaultBlockEntity",
			"BeaconBlockEntity",
			"BeehiveBlockEntity",
			"CommandBlockEntity",
			"ConduitBlockEntity",
			"BellBlockEntity",
			"SculkSensorBlockEntity",
			"CalibratedSculkSensorBlockEntity",
			"SculkShriekerBlockEntity",
			"SculkCatalystBlockEntity",
			"PistonMovingBlockEntity",
			"ChestBlockEntity",
			"TrappedChestBlockEntity",
			"EnderChestBlockEntity",
			"BarrelBlockEntity",
			"ShulkerBoxBlockEntity",
			"EnchantingTableBlockEntity"
	);

	/** The outcome of one simulation, used to tell the players when it was cut short. */
	public record Result(int found, int simulated, int ticksRequested, int ticksDone,
						 boolean countLimited, boolean timedOut) {
		static final Result NOTHING = new Result(0, 0, 0, 0, false, false);

		public boolean limited() {
			return countLimited || timedOut;
		}
	}

	private record Candidate(BlockEntity blockEntity, double distanceSqr) {
	}

	private NightSimulator() {
	}

	/** Ticks non-player block entities near the players in the given level {@code ticks} times. */
	public static Result simulate(MinecraftServer server, ServerLevel level, int ticks) {
		if (ticks <= 0) {
			return Result.NOTHING;
		}

		SleepAnywhereConfig config = SleepAnywhereConfig.get();
		List<Candidate> candidates = collect(level, config.simulationRadiusBlocks);
		int found = candidates.size();
		if (found == 0) {
			return Result.NOTHING;
		}

		boolean countLimited = false;
		int limit = config.maxSimulatedBlockEntities;
		if (limit > 0 && found > limit) {
			candidates.sort(Comparator.comparingDouble(Candidate::distanceSqr));
			candidates = candidates.subList(0, limit);
			countLimited = true;
			SleepAnywhere.LOGGER.warn("Night simulation: {} block entities found near players, only the nearest {} are simulated",
					found, limit);
		}

		List<BlockEntity> targets = new ArrayList<>(candidates.size());
		for (Candidate candidate : candidates) {
			targets.add(candidate.blockEntity());
		}

		long deadline = System.nanoTime() + TIME_BUDGET_NANOS;
		boolean timedOut = false;
		int done = 0;
		for (; done < ticks && !timedOut; done++) {
			if (System.nanoTime() > deadline) {
				timedOut = true;
				break;
			}

			int sinceCheck = 0;
			Iterator<BlockEntity> it = targets.iterator();
			while (it.hasNext()) {
				if (++sinceCheck >= TIME_CHECK_INTERVAL) {
					sinceCheck = 0;
					if (System.nanoTime() > deadline) {
						timedOut = true;
						break;
					}
				}

				BlockEntity blockEntity = it.next();
				if (blockEntity.isRemoved()) {
					it.remove();
					continue;
				}
				try {
					BlockEntityTicker<BlockEntity> ticker = tickerFor(level, blockEntity);
					if (ticker != null) {
						ticker.tick(level, blockEntity.getBlockPos(), blockEntity.getBlockState(), blockEntity);
					}
				} catch (RuntimeException e) {
					SleepAnywhere.LOGGER.error("Block entity {} failed during night simulation, skipping it",
							blockEntity.getClass().getName(), e);
					it.remove();
				}
			}
			if (timedOut) {
				// The pass that was cut short does not count as done.
				break;
			}
		}

		if (timedOut) {
			SleepAnywhere.LOGGER.warn("Night simulation stopped after {} of {} ticks (time budget, {} block entities)",
					done, ticks, candidates.size());
		}
		return new Result(found, candidates.size(), ticks, done, countLimited, timedOut);
	}

	/**
	 * Collects the tickable block entities whose horizontal distance to the nearest player is at most
	 * {@code radius} blocks. Only the chunks that the radius touches around each player are visited.
	 */
	private static List<Candidate> collect(ServerLevel level, int radius) {
		List<? extends Player> players = level.players();
		double radiusSqr = (double) radius * radius;

		Set<Long> chunkKeys = new HashSet<>();
		for (Player player : players) {
			if (player.isSpectator()) {
				continue;
			}
			int minChunkX = (player.blockPosition().getX() - radius) >> 4;
			int maxChunkX = (player.blockPosition().getX() + radius) >> 4;
			int minChunkZ = (player.blockPosition().getZ() - radius) >> 4;
			int maxChunkZ = (player.blockPosition().getZ() + radius) >> 4;
			for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
				for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
					chunkKeys.add((((long) chunkX) << 32) | (chunkZ & 0xFFFFFFFFL));
				}
			}
		}

		List<Candidate> result = new ArrayList<>();
		for (long key : chunkKeys) {
			LevelChunk chunk = level.getChunkSource().getChunkNow((int) (key >> 32), (int) key);
			if (chunk == null) {
				continue;
			}
			for (BlockEntity blockEntity : new ArrayList<>(chunk.getBlockEntities().values())) {
				if (SKIPPED.contains(blockEntity.getClass().getSimpleName()) || tickerFor(level, blockEntity) == null) {
					continue;
				}
				double distanceSqr = nearestPlayerDistanceSqr(players, blockEntity);
				if (distanceSqr <= radiusSqr) {
					result.add(new Candidate(blockEntity, distanceSqr));
				}
			}
		}
		return result;
	}

	/** Squared horizontal distance from the block entity to the nearest non-spectator player. */
	private static double nearestPlayerDistanceSqr(List<? extends Player> players, BlockEntity blockEntity) {
		double x = blockEntity.getBlockPos().getX() + 0.5;
		double z = blockEntity.getBlockPos().getZ() + 0.5;
		double best = Double.MAX_VALUE;
		for (Player player : players) {
			if (player.isSpectator()) {
				continue;
			}
			double dx = player.getX() - x;
			double dz = player.getZ() - z;
			best = Math.min(best, dx * dx + dz * dz);
		}
		return best;
	}

	@SuppressWarnings("unchecked")
	private static <T extends BlockEntity> BlockEntityTicker<T> tickerFor(ServerLevel level, T blockEntity) {
		BlockEntityType<T> type = (BlockEntityType<T>) blockEntity.getType();
		return blockEntity.getBlockState().getTicker(level, type);
	}
}
