package me.stoto.sleep_anywhere;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * Runs the regular block entity tickers (furnaces, brewing stands, modded barrels, ...)
 * extra times, so they progress while the night is skipped.
 */
public final class NightSimulator {
	/** Hard wall-clock limit, so a huge base can never freeze the server. */
	private static final long TIME_BUDGET_NANOS = 3_000_000_000L;

	/** Block entities with side effects that make no sense to repeat (mob spawning, effects, ...). */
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
			"PistonMovingBlockEntity"
	);

	private NightSimulator() {
	}

	/** Ticks non-player block entities near the players in the given level {@code ticks} times. */
	public static void simulate(MinecraftServer server, ServerLevel level, int ticks) {
		if (ticks <= 0) {
			return;
		}

		List<BlockEntity> targets = collect(server, level);
		if (targets.isEmpty()) {
			return;
		}

		long deadline = System.nanoTime() + TIME_BUDGET_NANOS;
		int done = 0;
		for (; done < ticks; done++) {
			if (System.nanoTime() > deadline) {
				SleepAnywhere.LOGGER.warn("Night simulation stopped after {} of {} ticks (time budget)", done, ticks);
				break;
			}

			Iterator<BlockEntity> it = targets.iterator();
			while (it.hasNext()) {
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
		}
	}

	private static List<BlockEntity> collect(MinecraftServer server, ServerLevel level) {
		int radius = server.getPlayerList().getSimulationDistance();

		Set<Long> chunkKeys = new HashSet<>();
		for (Player player : level.players()) {
			int centerX = player.blockPosition().getX() >> 4;
			int centerZ = player.blockPosition().getZ() >> 4;
			for (int dx = -radius; dx <= radius; dx++) {
				for (int dz = -radius; dz <= radius; dz++) {
					chunkKeys.add((((long) (centerX + dx)) << 32) | ((centerZ + dz) & 0xFFFFFFFFL));
				}
			}
		}

		List<BlockEntity> result = new ArrayList<>();
		for (long key : chunkKeys) {
			LevelChunk chunk = level.getChunkSource().getChunkNow((int) (key >> 32), (int) key);
			if (chunk == null) {
				continue;
			}
			for (BlockEntity blockEntity : new ArrayList<>(chunk.getBlockEntities().values())) {
				if (!SKIPPED.contains(blockEntity.getClass().getSimpleName()) && tickerFor(level, blockEntity) != null) {
					result.add(blockEntity);
				}
			}
		}
		return result;
	}

	@SuppressWarnings("unchecked")
	private static <T extends BlockEntity> BlockEntityTicker<T> tickerFor(ServerLevel level, T blockEntity) {
		BlockEntityType<T> type = (BlockEntityType<T>) blockEntity.getType();
		return blockEntity.getBlockState().getTicker(level, type);
	}
}
