package me.stoto.sleep_anywhere;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

/** Config stored in config/sleep_anywhere.json. */
public final class SleepAnywhereConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static SleepAnywhereConfig instance = new SleepAnywhereConfig();

	public boolean groundSleepEnabled = true;
	public int groundSleepDelayTicks = 200;
	public boolean requireAllPlayersSleeping = true;
	public boolean checkMonsters = true;
	public double monsterRadius = 8.0;
	public boolean advanceTimeTicks = true;
	public int maxSimulatedTicksPerSleep = 12000;
	/** Block entities farther than this (horizontally, in blocks) from every player are not simulated. */
	public int simulationRadiusBlocks = 32;
	/** At most this many block entities are simulated (the ones nearest to a player first). 0 = no limit. */
	public int maxSimulatedBlockEntities = 200;

	public static SleepAnywhereConfig get() {
		return instance;
	}

	public static void load() {
		Path path = FabricLoader.getInstance().getConfigDir().resolve("sleep_anywhere.json");

		if (Files.exists(path)) {
			try (Reader reader = Files.newBufferedReader(path)) {
				SleepAnywhereConfig loaded = GSON.fromJson(reader, SleepAnywhereConfig.class);
				instance = loaded != null ? loaded : new SleepAnywhereConfig();
			} catch (IOException | JsonParseException e) {
				// Keep the broken file untouched so the user can fix it.
				SleepAnywhere.LOGGER.error("Could not read {}, using defaults", path, e);
				instance = new SleepAnywhereConfig();
				instance.sanitize();
				return;
			}
		}

		instance.sanitize();

		// Write back so missing fields appear in the file.
		try (Writer writer = Files.newBufferedWriter(path)) {
			GSON.toJson(instance, writer);
		} catch (IOException e) {
			SleepAnywhere.LOGGER.error("Could not write {}", path, e);
		}
	}

	private void sanitize() {
		groundSleepDelayTicks = Math.max(0, groundSleepDelayTicks);
		if (Double.isNaN(monsterRadius) || monsterRadius < 0.0) {
			monsterRadius = 0.0;
		}
		monsterRadius = Math.min(monsterRadius, 64.0);
		maxSimulatedTicksPerSleep = Math.max(0, Math.min(maxSimulatedTicksPerSleep, 24000));
		simulationRadiusBlocks = Math.max(1, Math.min(simulationRadiusBlocks, 256));
		maxSimulatedBlockEntities = Math.max(0, maxSimulatedBlockEntities);
	}
}
