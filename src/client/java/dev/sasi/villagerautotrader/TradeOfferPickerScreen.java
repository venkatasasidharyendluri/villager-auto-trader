package dev.sasi.villagerautotrader;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class TradeOfferPickerScreen extends Screen {
	private static final int PAGE_SIZE = 8;

	private final Screen parent;
	private final Consumer<TradeRule> onSelect;
	private final ArrayList<Button> resultButtons = new ArrayList<>();
	private VillagerTypeFilter profession;
	private List<TradeCandidate> candidates = List.of();
	private List<TradeCandidate> filteredCandidates = List.of();
	private EditBox searchBox;
	private Button professionButton;
	private Button pageLabel;
	private Button emptyResultsButton;
	private int page;

	TradeOfferPickerScreen(
			Screen parent,
			VillagerTypeFilter profession,
			Consumer<TradeRule> onSelect
	) {
		super(Component.translatable("screen.villager_auto_trader.select_offer"));
		this.parent = parent;
		this.profession = profession;
		this.onSelect = onSelect;
	}

	@Override
	protected void init() {
		int centerX = width / 2;
		professionButton = addRenderableWidget(Button.builder(professionLabel(), button -> {
					profession = profession.next();
					page = 0;
					professionButton.setMessage(professionLabel());
					refreshCandidates();
				})
				.bounds(centerX - 225, 32, 130, 20)
				.build());

		searchBox = addRenderableWidget(new EditBox(
				font,
				centerX - 90,
				32,
				315,
				20,
				Component.translatable("screen.villager_auto_trader.search")
		));
		searchBox.setHint(Component.translatable("screen.villager_auto_trader.search_hint"));
		searchBox.setMaxLength(100);
		searchBox.setResponder(value -> {
			page = 0;
			filterCandidates();
		});

		emptyResultsButton = addRenderableWidget(Button.builder(
						Component.translatable("screen.villager_auto_trader.no_offers"),
						button -> {}
				)
				.bounds(centerX - 225, 64, 450, 23)
				.build());
		emptyResultsButton.active = false;

		for (int index = 0; index < PAGE_SIZE; index++) {
			int buttonIndex = index;
			Button resultButton = addRenderableWidget(Button.builder(Component.empty(), button -> {
						int selectedIndex = page * PAGE_SIZE + buttonIndex;
						if (selectedIndex < filteredCandidates.size()) {
							TradeCandidate candidate = filteredCandidates.get(selectedIndex);
							TradeRule rule = profession == VillagerTypeFilter.ANY
									? candidate.rule().withVillagerType(candidate.sourceType())
									: candidate.rule();
							onSelect.accept(rule);
							Minecraft.getInstance().setScreenAndShow(parent);
						}
					})
					.bounds(centerX - 225, 64 + index * 27, 450, 23)
					.build());
			resultButtons.add(resultButton);
		}

		addRenderableWidget(Button.builder(Component.translatable("screen.villager_auto_trader.previous"), button -> {
					if (page > 0) {
						page--;
						filterCandidates();
					}
				})
				.bounds(centerX - 150, 286, 90, 20)
				.build());

		pageLabel = addRenderableWidget(Button.builder(Component.empty(), button -> {})
				.bounds(centerX - 55, 286, 110, 20)
				.build());
		pageLabel.active = false;

		addRenderableWidget(Button.builder(Component.translatable("screen.villager_auto_trader.next"), button -> {
					if ((page + 1) * PAGE_SIZE < filteredCandidates.size()) {
						page++;
						filterCandidates();
					}
				})
				.bounds(centerX + 60, 286, 90, 20)
				.build());

		addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), button -> onClose())
				.bounds(centerX - 100, 316, 200, 20)
				.build());

		refreshCandidates();
	}

	@Override
	public void onClose() {
		Minecraft.getInstance().setScreenAndShow(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private void refreshCandidates() {
		if (Minecraft.getInstance().level == null) {
			candidates = List.of();
		} else {
			candidates = TradeCatalog.offers(Minecraft.getInstance().level, profession);
		}

		filterCandidates();
	}

	private void filterCandidates() {
		String query = searchBox == null ? "" : searchBox.getValue().toLowerCase(Locale.ROOT);
		filteredCandidates = candidates.stream()
				.filter(candidate -> query.isEmpty() || candidate.searchText().contains(query))
				.toList();
		emptyResultsButton.visible = filteredCandidates.isEmpty();

		int startIndex = page * PAGE_SIZE;
		for (int index = 0; index < resultButtons.size(); index++) {
			int candidateIndex = startIndex + index;
			Button button = resultButtons.get(index);
			boolean visible = candidateIndex < filteredCandidates.size();
			button.visible = visible;
			button.active = visible;
			if (visible) {
				button.setMessage(filteredCandidates.get(candidateIndex).label());
			}
		}

		int pageCount = Math.max(1, (filteredCandidates.size() + PAGE_SIZE - 1) / PAGE_SIZE);
		pageLabel.setMessage(Component.translatable(
				"screen.villager_auto_trader.page",
				page + 1,
				pageCount
		));
	}

	private Component professionLabel() {
		return Component.translatable(
				"screen.villager_auto_trader.profession_filter",
				Component.translatable(profession.translationKey())
		);
	}
}
