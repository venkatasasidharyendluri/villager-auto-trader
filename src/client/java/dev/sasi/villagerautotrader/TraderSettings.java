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
import java.util.UUID;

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
	private static final String SEARCH_RADIUS_KEY = "villagerSearchRadius";
	static final int MAX_TRADE_RULES = 5;
	static final int MAX_ROUTES = 100;
	static final int MAX_ROUTE_POINTS = 64;
	static final int MAX_ROUTE_NAME_LENGTH = 32;
	static final int MIN_SEARCH_RADIUS = 1;
	static final int MAX_SEARCH_RADIUS = 32;
	static final int MIN_DELAY_TICKS = 10;
	static final int MAX_DELAY_TICKS = 200;
	static final int MIN_CLOSE_DELAY_TICKS = 2;
	static final int MAX_CLOSE_DELAY_TICKS = 40;

	private final Path configFile;
	private int delayTicks = 30;
	private int closeDelayTicks = 5;
	private int searchRadius = 3;
	private List<TradeRule> tradeRules = defaultTradeRules();
	private final List<TradeRoute> routes = new ArrayList<>();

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

	int searchRadius() {
		return searchRadius;
	}

	double normalizedSearchRadius() {
		return (searchRadius - MIN_SEARCH_RADIUS)
				/ (double) (MAX_SEARCH_RADIUS - MIN_SEARCH_RADIUS);
	}

	void setTradeRules(List<TradeRule> tradeRules) {
		if (tradeRules.size() > MAX_TRADE_RULES) {
			throw new IllegalArgumentException("At most five trade rules are supported");
		}
		if (tradeRules.stream().anyMatch(rule -> !rule.isConfigured())) {
			throw new IllegalArgumentException("Every trade rule must select a villager offer");
		}
		this.tradeRules = List.copyOf(tradeRules);
	}

	List<TradeRoute> routes() {
		return List.copyOf(routes);
	}

	boolean canCreateRoute(String name) {
		String trimmedName = name.trim();
		return !trimmedName.isEmpty()
				&& trimmedName.length() <= MAX_ROUTE_NAME_LENGTH
				&& routes.size() < MAX_ROUTES
				&& isRouteNameAvailable(trimmedName, null);
	}

	boolean canSaveRouteName(String name, String routeId) {
		String trimmedName = name.trim();
		return !trimmedName.isEmpty()
				&& trimmedName.length() <= MAX_ROUTE_NAME_LENGTH
				&& isRouteNameAvailable(trimmedName, routeId);
	}

	TradeRoute createRoute(String name) {
		String trimmedName = name.trim();
		if (!canCreateRoute(trimmedName)) {
			throw new IllegalArgumentException("Invalid or duplicate route name");
		}
		TradeRoute route = new TradeRoute(UUID.randomUUID().toString(), trimmedName, tradeRules, List.of(), true);
		routes.add(route);
		save();
		return route;
	}

	void saveRoute(TradeRoute route) {
		if (route.name().isBlank()
				|| route.name().length() > MAX_ROUTE_NAME_LENGTH
				|| route.tradeRules().size() > MAX_TRADE_RULES
				|| route.points().size() > MAX_ROUTE_POINTS
				|| route.points().stream().anyMatch(point -> !Float.isFinite(point.yaw()))
				|| !isRouteNameAvailable(route.name(), route.id())) {
			throw new IllegalArgumentException("Invalid route");
		}

		for (int index = 0; index < routes.size(); index++) {
			if (routes.get(index).id().equals(route.id())) {
				routes.set(index, route);
				save();
				return;
			}
		}
		throw new IllegalArgumentException("Route does not exist");
	}

	void deleteRoute(String id) {
		if (routes.removeIf(route -> route.id().equals(id))) {
			save();
		}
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

	void setSearchRadius(int searchRadius) {
		this.searchRadius = Math.clamp(searchRadius, MIN_SEARCH_RADIUS, MAX_SEARCH_RADIUS);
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
		properties.setProperty(SEARCH_RADIUS_KEY, Integer.toString(searchRadius));
		properties.setProperty(TRADE_COUNT_KEY, Integer.toString(tradeRules.size()));
		writeTradeRules(properties, "trade.", tradeRules);

		properties.setProperty("route.count", Integer.toString(routes.size()));
		for (int index = 0; index < routes.size(); index++) {
			TradeRoute route = routes.get(index);
			String prefix = "route." + index + ".";
			properties.setProperty(prefix + "id", route.id());
			properties.setProperty(prefix + "name", route.name());
			properties.setProperty(prefix + "autoWalk", Boolean.toString(route.autoWalk()));
			properties.setProperty(prefix + "point.count", Integer.toString(route.points().size()));
			for (int pointIndex = 0; pointIndex < route.points().size(); pointIndex++) {
				TradeRoute.Point point = route.points().get(pointIndex);
				String pointPrefix = prefix + "point." + pointIndex + ".";
				properties.setProperty(pointPrefix + "x", Integer.toString(point.x()));
				properties.setProperty(pointPrefix + "y", Integer.toString(point.y()));
				properties.setProperty(pointPrefix + "z", Integer.toString(point.z()));
				properties.setProperty(pointPrefix + "yaw", Float.toString(point.yaw()));
			}
			properties.setProperty(prefix + "trade.count", Integer.toString(route.tradeRules().size()));
			writeTradeRules(properties, prefix + "trade.", route.tradeRules());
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
			String configuredSearchRadius = properties.getProperty(SEARCH_RADIUS_KEY);
			if (configuredSearchRadius != null) {
				setSearchRadius(Integer.parseInt(configuredSearchRadius));
			}

			String configuredTradeCount = properties.getProperty(TRADE_COUNT_KEY);
			if (configuredTradeCount != null) {
				int tradeCount = Math.clamp(
						Integer.parseInt(configuredTradeCount),
						0,
						MAX_TRADE_RULES
				);
				tradeRules = readTradeRules(properties, "trade.", tradeCount);
			}

			loadRoutes(properties);
		} catch (IOException | NumberFormatException exception) {
			LOGGER.error("Could not load Villager Auto Trader settings from {}", configFile, exception);
		}
	}

	private void loadRoutes(Properties properties) {
		int routeCount = Math.clamp(
				Integer.parseInt(properties.getProperty("route.count", "0")),
				0,
				MAX_ROUTES
		);
		for (int index = 0; index < routeCount; index++) {
			String prefix = "route." + index + ".";
			try {
				String id = properties.getProperty(prefix + "id");
				String name = properties.getProperty(prefix + "name");
				String configuredAutoWalk = properties.getProperty(prefix + "autoWalk", "true");
				if (id == null || name == null || name.isBlank() || name.length() > MAX_ROUTE_NAME_LENGTH) {
					LOGGER.warn("Skipping invalid route {} in {}", index, configFile);
					continue;
				}
				if (!configuredAutoWalk.equalsIgnoreCase("true")
						&& !configuredAutoWalk.equalsIgnoreCase("false")) {
					LOGGER.warn("Skipping route {} with invalid walking mode in {}", index, configFile);
					continue;
				}

				int pointCount = Math.clamp(
						Integer.parseInt(properties.getProperty(prefix + "point.count", "0")),
						0,
						MAX_ROUTE_POINTS
				);
				List<TradeRoute.Point> points = new ArrayList<>();
				for (int pointIndex = 0; pointIndex < pointCount; pointIndex++) {
					String pointPrefix = prefix + "point." + pointIndex + ".";
					float yaw = Float.parseFloat(properties.getProperty(pointPrefix + "yaw", ""));
					if (!Float.isFinite(yaw)) {
						throw new NumberFormatException("Route point yaw is not finite");
					}
					points.add(new TradeRoute.Point(
							Integer.parseInt(properties.getProperty(pointPrefix + "x", "")),
							Integer.parseInt(properties.getProperty(pointPrefix + "y", "")),
							Integer.parseInt(properties.getProperty(pointPrefix + "z", "")),
							yaw
					));
				}

				int tradeCount = Math.clamp(
						Integer.parseInt(properties.getProperty(prefix + "trade.count", "0")),
						0,
						MAX_TRADE_RULES
				);
				List<TradeRule> routeRules = readTradeRules(properties, prefix + "trade.", tradeCount);
				if (!isRouteNameAvailable(name, id) || routes.stream().anyMatch(route -> route.id().equals(id))) {
					LOGGER.warn("Skipping duplicate route {} in {}", name, configFile);
					continue;
				}
				routes.add(new TradeRoute(id, name, routeRules, points, Boolean.parseBoolean(configuredAutoWalk)));
			} catch (NumberFormatException exception) {
				LOGGER.warn("Skipping invalid route {} in {}", index, configFile, exception);
			}
		}
	}

	private boolean isRouteNameAvailable(String name, String exceptId) {
		return routes.stream().noneMatch(route ->
				!route.id().equals(exceptId) && route.name().equalsIgnoreCase(name)
		);
	}

	private static void writeTradeRules(Properties properties, String prefix, List<TradeRule> rules) {
		for (int index = 0; index < rules.size(); index++) {
			TradeRule rule = rules.get(index);
			String rulePrefix = prefix + index + ".";
			properties.setProperty(rulePrefix + "profession", rule.villagerType().id());
			if (rule.input() != null) {
				properties.setProperty(rulePrefix + "input", BuiltInRegistries.ITEM.getKey(rule.input()).toString());
			}
			if (rule.output() != null) {
				properties.setProperty(rulePrefix + "output", BuiltInRegistries.ITEM.getKey(rule.output()).toString());
			}
			if (rule.secondaryInput() != null) {
				properties.setProperty(
						rulePrefix + "input2",
						BuiltInRegistries.ITEM.getKey(rule.secondaryInput()).toString()
				);
			}
			if (!rule.enchantmentId().isBlank()) {
				properties.setProperty(rulePrefix + "enchantment", rule.enchantmentId());
				properties.setProperty(
						rulePrefix + "enchantmentLevel",
						Integer.toString(rule.enchantmentLevel())
				);
			}
		}
	}

	private List<TradeRule> readTradeRules(Properties properties, String prefix, int count) {
		List<TradeRule> loadedRules = new ArrayList<>();
		for (int index = 0; index < count; index++) {
			String rulePrefix = prefix + index + ".";
			Item input = readItem(properties.getProperty(rulePrefix + "input"));
			Item secondaryInput = readItem(properties.getProperty(rulePrefix + "input2"));
			Item output = readItem(properties.getProperty(rulePrefix + "output"));
			String enchantmentId = properties.getProperty(rulePrefix + "enchantment", "");
			int enchantmentLevel = Integer.parseInt(
					properties.getProperty(rulePrefix + "enchantmentLevel", "0")
			);
			Optional<VillagerTypeFilter> villagerType = VillagerTypeFilter.findById(
					properties.getProperty(rulePrefix + "profession", "any")
			);
			if (villagerType.isEmpty()
					|| secondaryInput == null && properties.containsKey(rulePrefix + "input2")
					|| (input == null) != (output == null)
					|| input == null && secondaryInput != null) {
				LOGGER.warn("Skipping invalid trade rule {} in {}", index, configFile);
				continue;
			}
			if (input == null) {
				loadedRules.add(TradeRule.empty(villagerType.get()));
			} else {
				loadedRules.add(new TradeRule(
						villagerType.get(),
						input,
						secondaryInput,
						output,
						enchantmentId,
						enchantmentLevel
				));
			}
		}
		return List.copyOf(loadedRules);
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
