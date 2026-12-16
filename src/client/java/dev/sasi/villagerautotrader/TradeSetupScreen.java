package dev.sasi.villagerautotrader;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

final class TradeSetupScreen extends Screen {
	private final Screen parent;
	private final TraderSettings settings;
	private final Consumer<TradeRoute> startTrading;
	private final List<TradeRule> rules;
	private TradeRoute route;
	private EditBox routeNameBox;

	TradeSetupScreen(
			Screen parent,
			TraderSettings settings,
			TradeRoute route,
			Consumer<TradeRoute> startTrading
	) {
		super(Component.translatable(route == null
				? "screen.villager_auto_trader.choose_trades"
				: "screen.villager_auto_trader.edit_route"));
		this.parent = parent;
		this.settings = settings;
		this.startTrading = startTrading;
		this.route = route;
		this.rules = validSavedRules(route == null ? settings.tradeRules() : route.tradeRules());
	}

	@Override
	protected void init() {
		int centerX = width / 2;
		int rowY = 58;
		int rowSpacing = 38;
		if (route != null) {
			routeNameBox = addRenderableWidget(new EditBox(
					font,
					centerX - 150,
					27,
					300,
					20,
					Component.translatable("screen.villager_auto_trader.route_name")
			));
			routeNameBox.setMaxLength(TraderSettings.MAX_ROUTE_NAME_LENGTH);
			routeNameBox.setValue(route.name());
		}

		for (int index = 0; index < rules.size(); index++) {
			TradeRule rule = rules.get(index);
			int rowIndex = index;
			int x = centerX - 235;
			int y = rowY + index * rowSpacing;

			addRenderableWidget(Button.builder(professionLabel(rule), button -> cycleProfession(rowIndex))
					.bounds(x, y, 92, 22)
					.build());

			addRenderableWidget(Button.builder(TradeCatalog.label(rule), button -> openOfferPicker(rowIndex))
					.bounds(x + 97, y, 333, 22)
					.build());

			addRenderableWidget(Button.builder(Component.literal("X"), button -> removeRule(rowIndex))
					.bounds(x + 430, y, 30, 22)
					.build());
		}

		int controlsY = rowY + rules.size() * rowSpacing + 8;
		Button addRuleButton = addRenderableWidget(Button.builder(
						Component.translatable("screen.villager_auto_trader.add_trade"),
						button -> addRule()
				)
				.bounds(centerX - 105, controlsY, 210, 22)
				.build());
		addRuleButton.active = rules.size() < TraderSettings.MAX_TRADE_RULES;

		int startY = controlsY + 34;
		if (route != null) {
			addRenderableWidget(Button.builder(
							Component.translatable(
									"screen.villager_auto_trader.add_route_point",
									route.points().size()
							),
							button -> addRoutePoint()
					)
					.bounds(centerX - 150, startY, 145, 22)
					.build());
			Button removePointButton = addRenderableWidget(Button.builder(
							Component.translatable("screen.villager_auto_trader.remove_route_point"),
							button -> removeRoutePoint()
					)
					.bounds(centerX + 5, startY, 145, 22)
					.build());
			removePointButton.active = !route.points().isEmpty();
			startY += 34;
		}

		Button startButton = addRenderableWidget(Button.builder(
						Component.translatable(route == null
								? "screen.villager_auto_trader.start"
								: "screen.villager_auto_trader.start_route"),
						button -> start()
				)
				.bounds(centerX - 105, startY, 100, 22)
				.build());
		startButton.active = !rules.isEmpty()
				&& rules.stream().allMatch(TradeRule::isConfigured)
				&& (route == null || !route.autoWalk() || !route.points().isEmpty());

		addRenderableWidget(Button.builder(
						Component.translatable(route == null ? "gui.cancel" : "gui.done"),
						button -> onClose()
				)
				.bounds(centerX + 5, startY, 100, 22)
				.build());
	}

	@Override
	public void onClose() {
		if (!saveRoute()) {
			return;
		}
		Minecraft.getInstance().setScreenAndShow(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private void cycleProfession(int index) {
		rules.set(index, TradeRule.empty(rules.get(index).villagerType().next()));
		rebuildWidgets();
	}

	private void openOfferPicker(int index) {
		TradeRule current = rules.get(index);
		Minecraft.getInstance().setScreenAndShow(new TradeOfferPickerScreen(
				this,
				current.villagerType(),
				rule -> {
					rules.set(index, rule);
				}
		));
	}

	private void addRule() {
		if (rules.size() >= TraderSettings.MAX_TRADE_RULES) {
			return;
		}
		rules.add(TradeRule.empty(VillagerTypeFilter.ANY));
		rebuildWidgets();
	}

	private void removeRule(int index) {
		rules.remove(index);
		rebuildWidgets();
	}

	private void start() {
		if (rules.isEmpty() || rules.stream().anyMatch(rule -> !rule.isConfigured())) {
			return;
		}
		if (route == null) {
			settings.setTradeRules(rules);
			settings.save();
		} else if (!saveRoute()) {
			return;
		}
		startTrading.accept(route);
		Minecraft.getInstance().setScreenAndShow(null);
	}

	private void addRoutePoint() {
		Minecraft client = Minecraft.getInstance();
		if (route.points().size() >= TraderSettings.MAX_ROUTE_POINTS) {
			if (client.player != null) {
				client.player.sendSystemMessage(
						Component.translatable("message.villager_auto_trader.route_point_limit")
				);
			}
			return;
		}
		if (client.player == null || !saveRoute()) {
			return;
		}
		BlockPos position = BlockPos.containing(client.player.getX(), client.player.getY(), client.player.getZ());
		List<TradeRoute.Point> points = new ArrayList<>(route.points());
		points.add(new TradeRoute.Point(
				position.getX(),
				position.getY(),
				position.getZ(),
				client.player.getYRot()
		));
		route = route.withPoints(points);
		settings.saveRoute(route);
		rebuildWidgets();
	}

	private void removeRoutePoint() {
		if (route.points().isEmpty() || !saveRoute()) {
			return;
		}
		List<TradeRoute.Point> points = new ArrayList<>(route.points());
		points.removeLast();
		route = route.withPoints(points);
		settings.saveRoute(route);
		rebuildWidgets();
	}

	private boolean saveRoute() {
		if (route == null) {
			return true;
		}
		String name = routeNameBox == null ? route.name() : routeNameBox.getValue().trim();
		if (!settings.canSaveRouteName(name, route.id())) {
			Minecraft client = Minecraft.getInstance();
			if (client.player != null) {
				client.player.sendSystemMessage(
						Component.translatable("message.villager_auto_trader.invalid_route_name")
				);
			}
			return false;
		}
		route = route.withName(name).withTradeRules(rules);
		settings.saveRoute(route);
		return true;
	}

	private Component professionLabel(TradeRule rule) {
		return Component.translatable(rule.villagerType().translationKey());
	}

	private List<TradeRule> validSavedRules(List<TradeRule> savedRules) {
		if (Minecraft.getInstance().level == null) {
			return new ArrayList<>(savedRules);
		}

		List<TradeCandidate> availableOffers = TradeCatalog.offers(
				Minecraft.getInstance().level,
				VillagerTypeFilter.ANY
		);
		if (availableOffers.isEmpty()) {
			return new ArrayList<>(savedRules);
		}

		List<TradeRule> validRules = new ArrayList<>();
		for (TradeRule savedRule : savedRules) {
			boolean valid = availableOffers.stream().anyMatch(candidate ->
					(savedRule.villagerType() == VillagerTypeFilter.ANY
							|| candidate.sourceType() == savedRule.villagerType())
							&& savedRule.matchesSignature(candidate.rule())
			);
			validRules.add(valid ? savedRule : TradeRule.empty(savedRule.villagerType()));
		}
		return validRules;
	}
}
