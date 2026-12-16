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

final class RouteListScreen extends Screen {
	private static final int PAGE_SIZE = 5;

	private final TraderSettings settings;
	private final Consumer<TradeRoute> startTrading;
	private final List<Button> routeButtons = new ArrayList<>();
	private final List<Button> addPointButtons = new ArrayList<>();
	private final List<Button> modeButtons = new ArrayList<>();
	private final List<Button> deleteButtons = new ArrayList<>();
	private EditBox nameBox;
	private Button pageLabel;
	private int page;

	RouteListScreen(TraderSettings settings, Consumer<TradeRoute> startTrading) {
		super(Component.translatable("screen.villager_auto_trader.routes"));
		this.settings = settings;
		this.startTrading = startTrading;
	}

	@Override
	protected void init() {
		routeButtons.clear();
		addPointButtons.clear();
		modeButtons.clear();
		deleteButtons.clear();
		int centerX = width / 2;
		nameBox = addRenderableWidget(new EditBox(
				font,
				centerX - 210,
				36,
				300,
				20,
				Component.translatable("screen.villager_auto_trader.route_name")
		));
		nameBox.setMaxLength(TraderSettings.MAX_ROUTE_NAME_LENGTH);
		Button createButton = addRenderableWidget(Button.builder(
						Component.translatable("screen.villager_auto_trader.create_route"),
						button -> createRoute()
				)
				.bounds(centerX + 95, 36, 115, 20)
				.build());
		createButton.active = false;
		nameBox.setResponder(value -> createButton.active = settings.routes().size() < TraderSettings.MAX_ROUTES
				&& settings.canCreateRoute(value));

		for (int index = 0; index < PAGE_SIZE; index++) {
			int rowIndex = index;
			Button routeButton = addRenderableWidget(Button.builder(Component.empty(), button -> {
						int selectedIndex = page * PAGE_SIZE + rowIndex;
						List<TradeRoute> routes = settings.routes();
						if (selectedIndex < routes.size()) {
							openRoute(routes.get(selectedIndex));
						}
					})
					.bounds(centerX - 210, 68 + index * 29, 160, 23)
					.build());
			routeButtons.add(routeButton);

			Button addPointButton = addRenderableWidget(Button.builder(
							Component.translatable("screen.villager_auto_trader.add_route_point_short"),
							button -> addRoutePoint(rowIndex)
					)
					.bounds(centerX - 45, 68 + index * 29, 85, 23)
					.build());
			addPointButtons.add(addPointButton);

			Button modeButton = addRenderableWidget(Button.builder(Component.empty(), button -> toggleMode(rowIndex))
					.bounds(centerX + 45, 68 + index * 29, 100, 23)
					.build());
			modeButtons.add(modeButton);

			Button deleteButton = addRenderableWidget(Button.builder(
							Component.translatable("screen.villager_auto_trader.delete_route"),
							button -> deleteRoute(rowIndex)
					)
					.bounds(centerX + 150, 68 + index * 29, 60, 23)
					.build());
			deleteButtons.add(deleteButton);
		}

		addRenderableWidget(Button.builder(Component.translatable("screen.villager_auto_trader.previous"), button -> {
					if (page > 0) {
						page--;
						refreshRoutes();
					}
				})
				.bounds(centerX - 150, 224, 90, 20)
				.build());
		pageLabel = addRenderableWidget(Button.builder(Component.empty(), button -> {})
				.bounds(centerX - 55, 224, 110, 20)
				.build());
		pageLabel.active = false;
		addRenderableWidget(Button.builder(Component.translatable("screen.villager_auto_trader.next"), button -> {
					if ((page + 1) * PAGE_SIZE < settings.routes().size()) {
						page++;
						refreshRoutes();
					}
				})
				.bounds(centerX + 60, 224, 90, 20)
				.build());

		addRenderableWidget(Button.builder(
						Component.translatable("screen.villager_auto_trader.quick_trade_setup"),
						button -> Minecraft.getInstance().setScreenAndShow(new TradeSetupScreen(
								this,
								settings,
								null,
								startTrading
						))
				)
				.bounds(centerX - 150, 258, 300, 20)
				.build());
		addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> onClose())
				.bounds(centerX - 100, 288, 200, 20)
				.build());

		refreshRoutes();
	}

	@Override
	public void onClose() {
		Minecraft.getInstance().setScreenAndShow(null);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private void createRoute() {
		String name = nameBox.getValue().trim();
		if (!settings.canCreateRoute(name)) {
			if (Minecraft.getInstance().player != null) {
				Minecraft.getInstance().player.sendSystemMessage(
						Component.translatable("message.villager_auto_trader.invalid_route_name")
				);
			}
			return;
		}
		openRoute(settings.createRoute(name));
	}

	private void openRoute(TradeRoute route) {
		Minecraft.getInstance().setScreenAndShow(new TradeSetupScreen(
				this,
				settings,
				route,
				startTrading
		));
	}

	private void deleteRoute(int rowIndex) {
		int selectedIndex = page * PAGE_SIZE + rowIndex;
		List<TradeRoute> routes = settings.routes();
		if (selectedIndex < routes.size()) {
			settings.deleteRoute(routes.get(selectedIndex).id());
			page = Math.min(page, Math.max(0, (settings.routes().size() - 1) / PAGE_SIZE));
			refreshRoutes();
		}
	}

	private void addRoutePoint(int rowIndex) {
		int selectedIndex = page * PAGE_SIZE + rowIndex;
		List<TradeRoute> routes = settings.routes();
		if (selectedIndex >= routes.size()) {
			return;
		}
		TradeRoute route = routes.get(selectedIndex);
		Minecraft client = Minecraft.getInstance();
		if (route.points().size() >= TraderSettings.MAX_ROUTE_POINTS) {
			if (client.player != null) {
				client.player.sendSystemMessage(
						Component.translatable("message.villager_auto_trader.route_point_limit")
				);
			}
			return;
		}

		if (client.player == null) {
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
		settings.saveRoute(route.withPoints(points));
		refreshRoutes();
	}

	private void toggleMode(int rowIndex) {
		int selectedIndex = page * PAGE_SIZE + rowIndex;
		List<TradeRoute> routes = settings.routes();
		if (selectedIndex < routes.size()) {
			TradeRoute route = routes.get(selectedIndex);
			settings.saveRoute(route.withAutoWalk(!route.autoWalk()));
			refreshRoutes();
		}
	}

	private void refreshRoutes() {
		List<TradeRoute> routes = settings.routes();
		for (int index = 0; index < PAGE_SIZE; index++) {
			int routeIndex = page * PAGE_SIZE + index;
			boolean visible = routeIndex < routes.size();
			Button routeButton = routeButtons.get(index);
			Button addPointButton = addPointButtons.get(index);
			Button modeButton = modeButtons.get(index);
			Button deleteButton = deleteButtons.get(index);
			routeButton.visible = visible;
			routeButton.active = visible;
			addPointButton.visible = visible;
			addPointButton.active = visible
					&& routes.get(routeIndex).points().size() < TraderSettings.MAX_ROUTE_POINTS;
			modeButton.visible = visible;
			modeButton.active = visible;
			deleteButton.visible = visible;
			deleteButton.active = visible;
			if (visible) {
				TradeRoute route = routes.get(routeIndex);
				routeButton.setMessage(Component.translatable(
						"screen.villager_auto_trader.route_entry",
						route.name(),
						route.points().size()
				));
				modeButton.setMessage(Component.translatable(
						route.autoWalk()
								? "screen.villager_auto_trader.auto_walk_enabled"
								: "screen.villager_auto_trader.manual_mode"
				));
			}
		}
		int pageCount = Math.max(1, (routes.size() + PAGE_SIZE - 1) / PAGE_SIZE);
		pageLabel.setMessage(Component.translatable(
				"screen.villager_auto_trader.page",
				page + 1,
				pageCount
		));
	}
}
