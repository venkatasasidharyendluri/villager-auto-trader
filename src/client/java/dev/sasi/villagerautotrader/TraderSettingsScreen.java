package dev.sasi.villagerautotrader;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class TraderSettingsScreen extends Screen {
	private static final int DELAY_TICK_STEPS = 2;
	private static final int SLIDER_STEPS =
			(TraderSettings.MAX_DELAY_TICKS - TraderSettings.MIN_DELAY_TICKS) / DELAY_TICK_STEPS;
	private static final int CLOSE_DELAY_STEPS =
			TraderSettings.MAX_CLOSE_DELAY_TICKS - TraderSettings.MIN_CLOSE_DELAY_TICKS;
	private static final int SEARCH_RADIUS_STEPS =
			TraderSettings.MAX_SEARCH_RADIUS - TraderSettings.MIN_SEARCH_RADIUS;

	private final Screen parent;
	private final TraderSettings settings;

	TraderSettingsScreen(Screen parent, TraderSettings settings) {
		super(Component.translatable("screen.villager_auto_trader.settings"));
		this.parent = parent;
		this.settings = settings;
	}

	@Override
	protected void init() {
		int centerX = width / 2;
		int delayY = height / 2 - 32;

		addRenderableWidget(new AbstractSliderButton(
				centerX - 150,
				delayY - 36,
				300,
				20,
				searchRadiusLabel(),
				settings.normalizedSearchRadius()
		) {
			@Override
			protected void updateMessage() {
				setMessage(searchRadiusLabel());
			}

			@Override
			protected void applyValue() {
				int step = (int) Math.round(value * SEARCH_RADIUS_STEPS);
				settings.setSearchRadius(TraderSettings.MIN_SEARCH_RADIUS + step);
			}
		});

		addRenderableWidget(new AbstractSliderButton(
				centerX - 150,
				delayY,
				300,
				20,
				delayLabel(),
				settings.normalizedDelay()
		) {
			@Override
			protected void updateMessage() {
				setMessage(delayLabel());
			}

			@Override
			protected void applyValue() {
				int step = (int) Math.round(value * SLIDER_STEPS);
				settings.setDelayTicks(TraderSettings.MIN_DELAY_TICKS + step * DELAY_TICK_STEPS);
			}
		});

		addRenderableWidget(new AbstractSliderButton(
			centerX - 150,
			delayY + 36,
			300,
			20,
			closeDelayLabel(),
			settings.normalizedCloseDelay()
		) {
			@Override
			protected void updateMessage() {
			setMessage(closeDelayLabel());
			}

			@Override
			protected void applyValue() {
			int closeDelayTicks = TraderSettings.MIN_CLOSE_DELAY_TICKS
					+ (int) Math.round(value * CLOSE_DELAY_STEPS);
			settings.setCloseDelayTicks(closeDelayTicks);
			}
		});

		addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> onClose())
			.bounds(centerX - 100, delayY + 72, 200, 20)
				.build());
	}

	@Override
	public void onClose() {
		settings.save();
		Minecraft.getInstance().setScreenAndShow(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private Component delayLabel() {
		return Component.translatable(
				"screen.villager_auto_trader.delay",
				settings.formattedDelay()
		);
	}

	private Component searchRadiusLabel() {
		return Component.translatable(
				"screen.villager_auto_trader.search_radius",
				settings.searchRadius()
		);
	}

	private Component closeDelayLabel() {
		return Component.translatable(
				"screen.villager_auto_trader.close_delay",
				settings.formattedCloseDelay()
		);
	}
}
