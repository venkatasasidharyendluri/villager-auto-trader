package dev.sasi.villagerautotrader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

final class TraderSettings {
	private static final Logger LOGGER = LoggerFactory.getLogger("Villager Auto Trader");
	private static final String DELAY_KEY = "villagerDelayTicks";
	private static final String CLOSE_DELAY_KEY = "emptyResultCloseTicks";
	private static final String TRADE_COUNT_KEY = "tradeCount";
	static final int MAX_TRADE_RULES = 4;
	static final int MIN_DELAY_TICKS = 10;
	static final int MAX_DELAY_TICKS = 200;
	static final int MIN_CLOSE_DELAY_TICKS = 2;
	static final int MAX_CLOSE_DELAY_TICKS = 40;

	private final Path configFile;
	private int delayTicks = 30;
	private int closeDelayTicks = 5;
	private List<TradeRule> tradeRules = defaultTradeRules();

	TraderSettings(Path gameDirectory) {
		configFile = gameDirectory.resolve("config").resolve("villager-auto-trader.properties");
		load();
	}

	int delayTicks() {
		return delayTicks;
	}

	double normalizedDelay() {
		return (delayTicks - MIN_DELAY_TICKS) / (double) (MAX_DELAY_TICKS - MIN_DELAY_TICKS);
	}

	int closeDelayTicks() {
		return closeDelayTicks;
	}

	double normalizedCloseDelay() {
		return (closeDelayTicks - MIN_CLOSE_DELAY_TICKS)
				/ (double) (MAX_CLOSE_DELAY_TICKS - MIN_CLOSE_DELAY_TICKS);
	}

	List<TradeRule> tradeRules() {
		return List.copyOf(tradeRules);
	}

	void setTradeRules(List<TradeRule> tradeRules) {
		if (tradeRules.size() > MAX_TRADE_RULES) {
			throw new IllegalArgumentException("At most four trade rules are supported");
		}
		if (tradeRules.stream().anyMatch(rule -> !rule.isConfigured())) {
			throw new IllegalArgumentException("Every trade rule must select a villager offer");
		}
		this.tradeRules = List.copyOf(tradeRules);
	}

	void setDelayTicks(int delayTicks) {
		this.delayTicks = Math.clamp(delayTicks, MIN_DELAY_TICKS, MAX_DELAY_TICKS);
	}

	void setCloseDelayTicks(int closeDelayTicks) {
		this.closeDelayTicks = Math.clamp(
				closeDelayTicks,
				MIN_CLOSE_DELAY_TICKS,
				MAX_CLOSE_DELAY_TICKS
		);
	}

	String formattedDelay() {
		return String.format(java.util.Locale.ROOT, "%.1f", delayTicks / 20.0);
	}

	String formattedCloseDelay() {
		return String.format(java.util.Locale.ROOT, "%.2f", closeDelayTicks / 20.0);
	}

	void save() {
		Properties properties = new Properties();
		properties.setProperty(DELAY_KEY, Integer.toString(delayTicks));
		properties.setProperty(CLOSE_DELAY_KEY, Integer.toString(closeDelayTicks));
		properties.setProperty(TRADE_COUNT_KEY, Integer.toString(tradeRules.size()));
		for (int index = 0; index < tradeRules.size(); index++) {
			TradeRule rule = tradeRules.get(index);
			String prefix = "trade." + index + ".";
			properties.setProperty(prefix + "profession", rule.villagerType().id());
			properties.setProperty(prefix + "input", BuiltInRegistries.ITEM.getKey(rule.input()).toString());
			properties.setProperty(prefix + "output", BuiltInRegistries.ITEM.getKey(rule.output()).toString());
			if (rule.secondaryInput() != null) {
				properties.setProperty(
						prefix + "input2",
						BuiltInRegistries.ITEM.getKey(rule.secondaryInput()).toString()
				);
			}
			if (!rule.enchantmentId().isBlank()) {
				properties.setProperty(prefix + "enchantment", rule.enchantmentId());
				properties.setProperty(prefix + "enchantmentLevel", Integer.toString(rule.enchantmentLevel()));
			}
		}

		try {
			Files.createDirectories(configFile.getParent());
			try (Writer writer = Files.newBufferedWriter(configFile)) {
				properties.store(writer, "Villager Auto Trader settings");
			}
		} catch (IOException exception) {
			LOGGER.error("Could not save Villager Auto Trader settings to {}", configFile, exception);
		}
	}

	private void load() {
		if (!Files.exists(configFile)) {
			return;
		}

		Properties properties = new Properties();
		try (Reader reader = Files.newBufferedReader(configFile)) {
			properties.load(reader);
			String configuredDelay = properties.getProperty(DELAY_KEY);
			if (configuredDelay != null) {
				delayTicks = Math.clamp(Integer.parseInt(configuredDelay), MIN_DELAY_TICKS, MAX_DELAY_TICKS);
			}
			String configuredCloseDelay = properties.getProperty(CLOSE_DELAY_KEY);
			if (configuredCloseDelay != null) {
				closeDelayTicks = Math.clamp(
						Integer.parseInt(configuredCloseDelay),
						MIN_CLOSE_DELAY_TICKS,
						MAX_CLOSE_DELAY_TICKS
				);
			}

			String configuredTradeCount = properties.getProperty(TRADE_COUNT_KEY);
			if (configuredTradeCount == null) {
				return;
			}

			int tradeCount = Math.clamp(
					Integer.parseInt(configuredTradeCount),
					0,
					MAX_TRADE_RULES
			);
			List<TradeRule> loadedRules = new ArrayList<>();
			for (int index = 0; index < tradeCount; index++) {
				String prefix = "trade." + index + ".";
				Item input = readItem(properties.getProperty(prefix + "input"));
				Item secondaryInput = readItem(properties.getProperty(prefix + "input2"));
				Item output = readItem(properties.getProperty(prefix + "output"));
				String enchantmentId = properties.getProperty(prefix + "enchantment", "");
				int enchantmentLevel = Integer.parseInt(
						properties.getProperty(prefix + "enchantmentLevel", "0")
				);
				Optional<VillagerTypeFilter> villagerType = VillagerTypeFilter.findById(
						properties.getProperty(prefix + "profession", "any")
				);
				if (input == null || output == null || villagerType.isEmpty()
						|| secondaryInput == null && properties.containsKey(prefix + "input2")) {
					LOGGER.warn("Skipping invalid trade rule {} in {}", index, configFile);
					continue;
				}
				loadedRules.add(new TradeRule(
						villagerType.get(),
						input,
						secondaryInput,
						output,
						enchantmentId,
						enchantmentLevel
				));
			}
			tradeRules = List.copyOf(loadedRules);
		} catch (IOException | NumberFormatException exception) {
			LOGGER.error("Could not load Villager Auto Trader settings from {}", configFile, exception);
		}
	}

	private static Item readItem(String id) {
		if (id == null) {
			return null;
		}
		Identifier identifier = Identifier.tryParse(id);
		return identifier == null ? null : BuiltInRegistries.ITEM.getOptional(identifier).orElse(null);
	}

	private static List<TradeRule> defaultTradeRules() {
		return List.of(
				new TradeRule(VillagerTypeFilter.BUTCHER, Items.PORKCHOP, Items.EMERALD),
				new TradeRule(VillagerTypeFilter.MASON, Items.CLAY_BALL, Items.EMERALD),
				new TradeRule(VillagerTypeFilter.FARMER, Items.EMERALD, Items.APPLE),
				new TradeRule(VillagerTypeFilter.FARMER, Items.CARROT, Items.EMERALD)
		);
	}
}
