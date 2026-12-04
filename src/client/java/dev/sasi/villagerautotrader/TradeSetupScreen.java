package dev.sasi.villagerautotrader;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class TradeSetupScreen extends Screen {
	private final Screen parent;
	private final TraderSettings settings;
	private final Runnable startTrading;
	private final List<TradeRule> rules;

	TradeSetupScreen(Screen parent, TraderSettings settings, Runnable startTrading) {
		super(Component.translatable("screen.villager_auto_trader.choose_trades"));
		this.parent = parent;
		this.settings = settings;
		this.startTrading = startTrading;
		this.rules = validSavedRules(settings.tradeRules());
	}

	@Override
	protected void init() {
		int centerX = width / 2;
		int rowY = 58;
		int rowSpacing = 38;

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

		Button startButton = addRenderableWidget(Button.builder(
						Component.translatable("screen.villager_auto_trader.start"),
						button -> start()
				)
				.bounds(centerX - 105, controlsY + 34, 100, 22)
				.build());
		startButton.active = !rules.isEmpty() && rules.stream().allMatch(TradeRule::isConfigured);

		addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), button -> onClose())
				.bounds(centerX + 5, controlsY + 34, 100, 22)
				.build());
	}

	@Override
	public void onClose() {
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
		settings.setTradeRules(rules);
		settings.save();
		startTrading.run();
		Minecraft.getInstance().setScreenAndShow(parent);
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
