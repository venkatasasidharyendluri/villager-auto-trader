package dev.sasi.villagerautotrader;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;

public final class VillagerAutoTraderClient implements ClientModInitializer {
	private static final int MAX_OPEN_TICKS = 40;
	private static final int SEARCH_INTERVAL_TICKS = 10;
	private static final int TRADE_RESULT_SLOT = 2;
	private static final double NAVIGATION_RADIUS = 32.0;
	private static final double NAVIGATION_RADIUS_SQUARED = NAVIGATION_RADIUS * NAVIGATION_RADIUS;
	private static final double VILLAGER_INTERACTION_DISTANCE_SQUARED = 9.0;
	private static TraderSettings settings;

	private KeyMapping tradeKey;
	private final Set<UUID> visitedVillagers = new HashSet<>();
	private final Set<UUID> queuedVillagers = new HashSet<>();
	private final Queue<Villager> pendingVillagers = new ArrayDeque<>();
	private List<TradeRule> activeTradeRules = List.of();
	private TradeRoute activeRoute;
	private int routePointIndex;
	private boolean waitedForRoutePointSearch;
	private TradeState state = TradeState.STOPPED;
	private int waitTicks;
	private boolean forwardKeyWasDownBeforeAutomation;
	private boolean sprintKeyWasDownBeforeAutomation;
	private double traversalOriginX;
	private double traversalOriginZ;
	private double traversalForwardX;
	private double traversalForwardZ;
	private double traversalLateralX;
	private double traversalLateralZ;
	private double firstRowLateral = Double.NaN;
	private double firstVillagerForward;
	private UUID firstVillagerId;
	private MerchantMenu activeMenu;
	private Villager activeVillager;
	private List<BlockPos> activePath = List.of();
	private int activePathIndex;
	private int activeOfferIndex = -1;
	private boolean refillAttempted;
	private boolean tradeHintSent;
	private UUID lastManualRangeHintVillager;

	@Override
	public void onInitializeClient() {
		tradeKey = registerTradeKeyMapping(
				new KeyMapping(
						"key.villager_auto_trader.trade",
						InputConstants.Type.KEYBOARD,
						InputConstants.KEY_G,
						KeyMapping.Category.MISC
				)
		);
		settings = new TraderSettings(Minecraft.getInstance().gameDirectory.toPath());

		ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
	}

	private static KeyMapping registerTradeKeyMapping(KeyMapping keyMapping) {
		try {
			Class<?> contextType = Class.forName("net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingContext");
			Object inGameContext = contextType.getField("IN_GAME").get(null);
			Object registeredKey = KeyMappingHelper.class
					.getMethod("registerKeyMapping", KeyMapping.class, contextType)
					.invoke(null, keyMapping, inGameContext);
			if (registeredKey instanceof KeyMapping registeredMapping) {
				return registeredMapping;
			}
			throw new IllegalStateException("Fabric API returned an invalid key mapping");
		} catch (ClassNotFoundException missingContextApi) {
			return KeyMappingHelper.registerKeyMapping(keyMapping);
		} catch (ReflectiveOperationException exception) {
			throw new IllegalStateException("Could not register the trade key mapping", exception);
		}
	}

	static TraderSettings settings() {
		return settings;
	}

	private void onClientTick(Minecraft client) {
		if (client.player == null || client.level == null) {
			stopAutomation(client, false);
			return;
		}

		while (tradeKey.consumeClick()) {
			if (state == TradeState.STOPPED) {
				client.setScreenAndShow(new RouteListScreen(
						settings,
						route -> startAutomation(client, route)
				));
			} else if (state == TradeState.PAUSED_FOR_INVENTORY) {
				resumeAfterInventoryPause(client);
			} else {
				stopAutomation(client, true);
			}
		}

		switch (state) {
			case SEEKING -> seekVillager(client);
			case APPROACHING -> approachVillager(client);
			case ROUTE_APPROACHING -> approachRoutePoint(client);
			case WAITING_FOR_SCREEN -> waitForMerchantScreen(client);
			case TRADING -> executeTrade(client);
			case COOLDOWN -> waitForNextVillager();
			case PAUSED_FOR_INVENTORY -> {
			}
			case STOPPED -> {
			}
		}
	}

	private void startAutomation(Minecraft client, TradeRoute route) {
		visitedVillagers.clear();
		queuedVillagers.clear();
		pendingVillagers.clear();
		activeRoute = route;
		activeTradeRules = route == null ? settings.tradeRules() : route.tradeRules();
		routePointIndex = 0;
		waitedForRoutePointSearch = false;
		lastManualRangeHintVillager = null;
		waitTicks = 0;
		forwardKeyWasDownBeforeAutomation = client.options.keyUp.isDown();
		sprintKeyWasDownBeforeAutomation = client.options.keySprint.isDown();
		stopAutomatedMovement(client);
		traversalOriginX = client.player.getX();
		traversalOriginZ = client.player.getZ();
		double yaw = Math.toRadians(client.player.getYRot());
		traversalForwardX = -Math.sin(yaw);
		traversalForwardZ = Math.cos(yaw);
		traversalLateralX = Math.cos(yaw);
		traversalLateralZ = Math.sin(yaw);
		firstRowLateral = Double.NaN;
		firstVillagerId = null;
		activePath = List.of();
		activePathIndex = 0;
		tradeHintSent = false;
		if (activeRoute == null) {
			state = TradeState.SEEKING;
			client.player.sendSystemMessage(Component.translatable("message.villager_auto_trader.started"));
		} else if (activeRoute.autoWalk()) {
			beginRoutePoint(client);
			client.player.sendSystemMessage(Component.translatable(
					"message.villager_auto_trader.started_route",
					activeRoute.name()
			));
		} else {
			state = TradeState.SEEKING;
			client.player.sendSystemMessage(Component.translatable(
					"message.villager_auto_trader.started_manual_route",
					activeRoute.name()
			));
		}
	}

	private void stopAutomation(Minecraft client, boolean notify) {
		boolean wasActive = state != TradeState.STOPPED;
		client.options.keyUp.setDown(forwardKeyWasDownBeforeAutomation);
		client.options.keySprint.setDown(sprintKeyWasDownBeforeAutomation);
		forwardKeyWasDownBeforeAutomation = false;
		sprintKeyWasDownBeforeAutomation = false;
		if (client.player != null && client.player.containerMenu instanceof MerchantMenu) {
			client.player.closeContainer();
		}
		state = TradeState.STOPPED;
		waitTicks = 0;
		activeMenu = null;
		activeVillager = null;
		activePath = List.of();
		activePathIndex = 0;
		activeOfferIndex = -1;
		activeTradeRules = List.of();
		activeRoute = null;
		routePointIndex = 0;
		waitedForRoutePointSearch = false;
		lastManualRangeHintVillager = null;
		refillAttempted = false;
		visitedVillagers.clear();
		queuedVillagers.clear();
		pendingVillagers.clear();
		if (notify && wasActive && client.player != null) {
			client.player.sendSystemMessage(Component.translatable("message.villager_auto_trader.stopped"));
		}
	}

	private void resumeAfterInventoryPause(Minecraft client) {
		if (activeVillager == null || !activeVillager.isAlive()) {
			activeVillager = null;
			activeMenu = null;
			activePath = List.of();
			activePathIndex = 0;
			state = TradeState.SEEKING;
			waitTicks = 0;
			client.player.sendSystemMessage(Component.translatable(
					"message.villager_auto_trader.inventory_resumed"
			));
			return;
		}

		activeMenu = null;
		activeOfferIndex = -1;
		refillAttempted = false;
		waitTicks = 0;
		stopAutomatedMovement(client);
		if (activeRoute != null && !activeRoute.autoWalk()) {
			visitedVillagers.remove(activeVillager.getUUID());
			activeVillager = null;
			state = TradeState.SEEKING;
		} else {
			activePath = findPathToVillager(client, activeVillager);
			activePathIndex = 0;
			state = TradeState.APPROACHING;
		}
		client.player.sendSystemMessage(Component.translatable(
				"message.villager_auto_trader.inventory_resumed"
		));
	}

	private void pauseForFullInventory(Minecraft client) {
		stopAutomatedMovement(client);
		if (client.player.containerMenu instanceof MerchantMenu) {
			client.player.closeContainer();
		}
		activeMenu = null;
		activeOfferIndex = -1;
		refillAttempted = false;
		waitTicks = 0;
		state = TradeState.PAUSED_FOR_INVENTORY;
		client.player.sendSystemMessage(Component.translatable(
				"message.villager_auto_trader.inventory_full_paused"
		));
	}

	private void seekVillager(Minecraft client) {
		if (client.gameMode == null
				|| !client.mouseHandler.isMouseGrabbed()
				|| !(client.player.containerMenu instanceof InventoryMenu)) {
			return;
		}

		if (waitTicks > 0) {
			waitTicks--;
			return;
		}

		if (activeRoute != null && !activeRoute.autoWalk()) {
			seekAimedVillager(client);
			return;
		}

		if (pendingVillagers.isEmpty()) {
			refreshVillagerQueue(client);
		}

		Villager villager = null;
		while (!pendingVillagers.isEmpty()) {
			Villager candidate = pendingVillagers.remove();
			queuedVillagers.remove(candidate.getUUID());
			if (candidate.isAlive() && !visitedVillagers.contains(candidate.getUUID())) {
				villager = candidate;
				break;
			}
		}
		if (villager == null) {
			if (activeRoute != null) {
				if (!waitedForRoutePointSearch) {
					waitedForRoutePointSearch = true;
					waitTicks = SEARCH_INTERVAL_TICKS;
				} else {
					advanceRoutePoint();
				}
				return;
			}
			waitTicks = SEARCH_INTERVAL_TICKS;
			return;
		}

		visitedVillagers.add(villager.getUUID());
		activeVillager = villager;
		activePath = findPathToVillager(client, villager);
		activePathIndex = 0;
		if (activePath.isEmpty() && !canInteractWithVillager(client, villager)) {
			skipUnreachableVillager(client);
			return;
		}
		state = TradeState.APPROACHING;
		waitTicks = 0;
	}

	private void seekAimedVillager(Minecraft client) {
		if (!(client.hitResult instanceof EntityHitResult hit)
				|| !(hit.getEntity() instanceof Villager villager)
				|| !villager.isAlive()
				|| visitedVillagers.contains(villager.getUUID())
				|| !matchesSelectedProfession(villager)) {
			waitTicks = SEARCH_INTERVAL_TICKS;
			return;
		}

		if (!canInteractWithVillager(client, villager)) {
			if (!villager.getUUID().equals(lastManualRangeHintVillager)) {
				client.player.sendSystemMessage(Component.translatable(
						"message.villager_auto_trader.manual_target_out_of_range"
				));
				lastManualRangeHintVillager = villager.getUUID();
			}
			waitTicks = SEARCH_INTERVAL_TICKS;
			return;
		}

		lastManualRangeHintVillager = null;
		visitedVillagers.add(villager.getUUID());
		activeVillager = villager;
		client.gameMode.interact(
				client.player,
				villager,
				new EntityHitResult(villager),
				InteractionHand.MAIN_HAND
		);
		state = TradeState.WAITING_FOR_SCREEN;
		waitTicks = 0;
	}

	private void refreshVillagerQueue(Minecraft client) {
		double centerX = client.player.getX();
		double centerY = client.player.getY();
		double centerZ = client.player.getZ();
		double searchRadius = settings.searchRadius();
		double searchRadiusSquared = searchRadius * searchRadius;
		if (activeRoute != null) {
			TradeRoute.Point point = activeRoute.points().get(routePointIndex);
			centerX = point.x() + 0.5;
			centerY = point.y() + 0.5;
			centerZ = point.z() + 0.5;
		}
		AABB searchArea = new AABB(
				centerX - searchRadius,
				centerY - searchRadius,
				centerZ - searchRadius,
				centerX + searchRadius,
				centerY + searchRadius,
				centerZ + searchRadius
		);
		List<Villager> candidates = new ArrayList<>();
		for (Villager villager : client.level.getEntitiesOfClass(
				Villager.class,
				searchArea,
				candidate -> candidate.isAlive()
						&& !visitedVillagers.contains(candidate.getUUID())
						&& !queuedVillagers.contains(candidate.getUUID())
						&& matchesSelectedProfession(candidate)
						&& belongsToCurrentRoutePoint(candidate)
		)) {
			double dx = villager.getX() - centerX;
			double dy = villager.getY() - centerY;
			double dz = villager.getZ() - centerZ;
			if (dx * dx + dy * dy + dz * dz <= searchRadiusSquared) {
				candidates.add(villager);
			}
		}

		if (candidates.isEmpty()) {
			return;
		}

		if (Double.isNaN(firstRowLateral)) {
			Villager firstVillager = candidates.stream()
					.min(Comparator.comparingDouble(client.player::distanceToSqr))
					.orElseThrow();
			firstRowLateral = lateralProjection(firstVillager);
			firstVillagerForward = forwardProjection(firstVillager);
			firstVillagerId = firstVillager.getUUID();
		}

		for (Villager villager : orderVillagersRowMajor(candidates)) {
			queuedVillagers.add(villager.getUUID());
			pendingVillagers.add(villager);
		}
	}

	private List<Villager> orderVillagersRowMajor(List<Villager> villagers) {
		List<Villager> lateralOrder = new ArrayList<>(villagers);
		lateralOrder.sort(Comparator.comparingDouble(this::lateralProjection));

		List<List<Villager>> rows = new ArrayList<>();
		for (Villager villager : lateralOrder) {
			double lateral = lateralProjection(villager);
			List<Villager> matchingRow = null;
			double nearestRowDistance = 1.25;
			for (List<Villager> row : rows) {
				double rowDistance = Math.abs(rowLateral(row) - lateral);
				if (rowDistance <= nearestRowDistance) {
					matchingRow = row;
					nearestRowDistance = rowDistance;
				}
			}

			if (matchingRow == null) {
				matchingRow = new ArrayList<>();
				rows.add(matchingRow);
			}
			matchingRow.add(villager);
		}

		rows.sort(Comparator
				.comparingDouble((List<Villager> row) -> Math.abs(rowLateral(row) - firstRowLateral))
				.thenComparingDouble(this::rowLateral));

		List<Villager> ordered = new ArrayList<>(villagers.size());
		for (List<Villager> row : rows) {
			if (row.stream().anyMatch(villager -> villager.getUUID().equals(firstVillagerId))) {
				row.sort(Comparator.comparingDouble(this::firstRowOrder));
			} else {
				row.sort(Comparator.comparingDouble(this::forwardProjection));
			}
			ordered.addAll(row);
		}

		return ordered;
	}

	private double firstRowOrder(Villager villager) {
		if (villager.getUUID().equals(firstVillagerId)) {
			return 0.0;
		}
		double forwardDistance = forwardProjection(villager) - firstVillagerForward;
		return forwardDistance >= 0.0
				? forwardDistance
				: NAVIGATION_RADIUS + Math.abs(forwardDistance);
	}

	private double rowLateral(List<Villager> row) {
		return row.stream().mapToDouble(this::lateralProjection).average().orElse(0.0);
	}

	private double forwardProjection(Villager villager) {
		return (villager.getX() - traversalOriginX) * traversalForwardX
				+ (villager.getZ() - traversalOriginZ) * traversalForwardZ;
	}

	private double lateralProjection(Villager villager) {
		return (villager.getX() - traversalOriginX) * traversalLateralX
				+ (villager.getZ() - traversalOriginZ) * traversalLateralZ;
	}

	private boolean matchesSelectedProfession(Villager villager) {
		String professionId = professionId(villager);
		for (TradeRule rule : activeTradeRules) {
			if (rule.villagerType() == VillagerTypeFilter.ANY
					|| rule.villagerType().id().equals(professionId)) {
				return true;
			}
		}
		return false;
	}

	private boolean belongsToCurrentRoutePoint(Villager villager) {
		if (activeRoute == null) {
			return true;
		}

		TradeRoute.Point currentPoint = activeRoute.points().get(routePointIndex);
		double currentDistance = distanceSquaredToRoutePoint(villager, currentPoint);
		for (int index = 0; index < activeRoute.points().size(); index++) {
			if (index == routePointIndex) {
				continue;
			}
			double otherDistance = distanceSquaredToRoutePoint(villager, activeRoute.points().get(index));
			if (otherDistance < currentDistance || otherDistance == currentDistance && index < routePointIndex) {
				return false;
			}
		}
		return true;
	}

	private double distanceSquaredToRoutePoint(Villager villager, TradeRoute.Point point) {
		double dx = villager.getX() - (point.x() + 0.5);
		double dy = villager.getY() - (point.y() + 0.5);
		double dz = villager.getZ() - (point.z() + 0.5);
		return dx * dx + dy * dy + dz * dz;
	}

	private List<BlockPos> findPathToVillager(Minecraft client, Villager villager) {
		BlockPos start = BlockPos.containing(
				client.player.getX(),
				client.player.getY() + 0.1,
				client.player.getZ()
		);
		Set<BlockPos> goals = findInteractionPositions(client, villager, start.getY());
		if (goals.isEmpty()) {
			return List.of();
		}

		Queue<BlockPos> frontier = new ArrayDeque<>();
		Map<BlockPos, BlockPos> previous = new HashMap<>();
		Set<BlockPos> visited = new HashSet<>();
		frontier.add(start);
		visited.add(start);

		while (!frontier.isEmpty()) {
			BlockPos current = frontier.remove();
			if (goals.contains(current)) {
				return buildPath(start, current, previous);
			}

			addWalkableNeighbor(client, start, current.east(), current, frontier, previous, visited);
			addWalkableNeighbor(client, start, current.west(), current, frontier, previous, visited);
			addWalkableNeighbor(client, start, current.south(), current, frontier, previous, visited);
			addWalkableNeighbor(client, start, current.north(), current, frontier, previous, visited);
		}

		return List.of();
	}

	private List<BlockPos> findPathToRoutePoint(Minecraft client, TradeRoute.Point point) {
		BlockPos start = BlockPos.containing(
				client.player.getX(),
				client.player.getY() + 0.1,
				client.player.getZ()
		);
		BlockPos target = new BlockPos(point.x(), point.y(), point.z());
		boolean targetInRange = isWithinNavigationRadius(start, target);
		BlockPos closest = start;
		double closestDistance = horizontalDistanceSquared(start, target);

		Queue<BlockPos> frontier = new ArrayDeque<>();
		Map<BlockPos, BlockPos> previous = new HashMap<>();
		Set<BlockPos> visited = new HashSet<>();
		frontier.add(start);
		visited.add(start);

		while (!frontier.isEmpty()) {
			BlockPos current = frontier.remove();
			if (current.equals(target)) {
				return buildPath(start, current, previous);
			}

			double distance = horizontalDistanceSquared(current, target);
			if (distance < closestDistance) {
				closest = current;
				closestDistance = distance;
			}

			addWalkableNeighbor(client, start, current.east(), current, frontier, previous, visited);
			addWalkableNeighbor(client, start, current.west(), current, frontier, previous, visited);
			addWalkableNeighbor(client, start, current.south(), current, frontier, previous, visited);
			addWalkableNeighbor(client, start, current.north(), current, frontier, previous, visited);
		}

		if (targetInRange || closest.equals(start)) {
			return List.of();
		}
		return buildPath(start, closest, previous);
	}

	private double horizontalDistanceSquared(BlockPos first, BlockPos second) {
		double dx = first.getX() - second.getX();
		double dz = first.getZ() - second.getZ();
		return dx * dx + dz * dz;
	}

	private void beginRoutePoint(Minecraft client) {
		TradeRoute.Point point = activeRoute.points().get(routePointIndex);
		BlockPos target = new BlockPos(point.x(), point.y(), point.z());
		if (atRoutePoint(client, target)) {
			arriveAtRoutePoint(point);
			return;
		}
		stopAutomatedMovement(client);
		activePath = findPathToRoutePoint(client, point);
		activePathIndex = 0;
		state = TradeState.ROUTE_APPROACHING;
		if (activePath.isEmpty()) {
			skipRoutePoint(client);
		}
	}

	private void approachRoutePoint(Minecraft client) {
		TradeRoute.Point point = activeRoute.points().get(routePointIndex);
		BlockPos target = new BlockPos(point.x(), point.y(), point.z());
		if (atRoutePoint(client, target)) {
			stopAutomatedMovement(client);
			arriveAtRoutePoint(point);
			return;
		}
		if (!client.mouseHandler.isMouseGrabbed()) {
			stopAutomatedMovement(client);
			return;
		}
		if (waitTicks > 0) {
			waitTicks--;
			return;
		}
		if (client.player.horizontalCollision) {
			skipRoutePoint(client);
			return;
		}
		if (activePathIndex >= activePath.size()) {
			beginRoutePoint(client);
			return;
		}

		BlockPos waypoint = activePath.get(activePathIndex);
		if (!isWalkablePosition(client, waypoint)) {
			skipRoutePoint(client);
			return;
		}
		if (moveToWaypoint(client, waypoint)) {
			activePathIndex++;
			return;
		}
	}

	private boolean atRoutePoint(Minecraft client, BlockPos target) {
		BlockPos playerPosition = BlockPos.containing(
				client.player.getX(),
				client.player.getY() + 0.1,
				client.player.getZ()
		);
		return playerPosition.equals(target);
	}

	private void arriveAtRoutePoint(TradeRoute.Point point) {
		traversalOriginX = point.x() + 0.5;
		traversalOriginZ = point.z() + 0.5;
		double yaw = Math.toRadians(point.yaw());
		traversalForwardX = -Math.sin(yaw);
		traversalForwardZ = Math.cos(yaw);
		traversalLateralX = Math.cos(yaw);
		traversalLateralZ = Math.sin(yaw);
		firstRowLateral = Double.NaN;
		firstVillagerId = null;
		waitedForRoutePointSearch = false;
		activePath = List.of();
		activePathIndex = 0;
		waitTicks = 0;
		state = TradeState.SEEKING;
	}

	private void skipRoutePoint(Minecraft client) {
		stopAutomatedMovement(client);
		client.player.sendSystemMessage(Component.translatable(
				"message.villager_auto_trader.route_point_unreachable"
		));
		advanceRoutePoint();
		waitTicks = SEARCH_INTERVAL_TICKS;
	}

	private void advanceRoutePoint() {
		pendingVillagers.clear();
		queuedVillagers.clear();
		activePath = List.of();
		activePathIndex = 0;
		routePointIndex++;
		if (routePointIndex >= activeRoute.points().size()) {
			routePointIndex = 0;
			visitedVillagers.clear();
		}
		state = TradeState.ROUTE_APPROACHING;
	}

	private Set<BlockPos> findInteractionPositions(Minecraft client, Villager villager, int feetY) {
		Set<BlockPos> positions = new HashSet<>();
		BlockPos villagerPosition = BlockPos.containing(villager.getX(), feetY, villager.getZ());
		double eyeHeight = client.player.getEyeY() - client.player.getY();

		for (int x = villagerPosition.getX() - 3; x <= villagerPosition.getX() + 3; x++) {
			for (int z = villagerPosition.getZ() - 3; z <= villagerPosition.getZ() + 3; z++) {
				BlockPos position = new BlockPos(x, feetY, z);
				if (!isWalkablePosition(client, position)) {
					continue;
				}

				double centerX = x + 0.5;
				double centerZ = z + 0.5;
				double dx = centerX - villager.getX();
				double dy = feetY - villager.getY();
				double dz = centerZ - villager.getZ();
				if (dx * dx + dy * dy + dz * dz > VILLAGER_INTERACTION_DISTANCE_SQUARED
						|| !hasClearPathFrom(
								client,
								new Vec3(centerX, feetY + eyeHeight, centerZ),
								villager.getEyePosition()
						)) {
					continue;
				}

				positions.add(position);
			}
		}

		return positions;
	}

	private void addWalkableNeighbor(
			Minecraft client,
			BlockPos start,
			BlockPos neighbor,
			BlockPos current,
			Queue<BlockPos> frontier,
			Map<BlockPos, BlockPos> previous,
			Set<BlockPos> visited
	) {
		if (visited.contains(neighbor)
				|| !isWithinNavigationRadius(start, neighbor)
				|| !isWalkablePosition(client, neighbor)) {
			return;
		}

		visited.add(neighbor);
		previous.put(neighbor, current);
		frontier.add(neighbor);
	}

	private boolean isWithinNavigationRadius(BlockPos start, BlockPos position) {
		double dx = position.getX() + 0.5 - (start.getX() + 0.5);
		double dz = position.getZ() + 0.5 - (start.getZ() + 0.5);
		return dx * dx + dz * dz <= NAVIGATION_RADIUS_SQUARED;
	}

	private boolean isWalkablePosition(Minecraft client, BlockPos feetPosition) {
		BlockPos supportPosition = feetPosition.below();
		BlockPos headPosition = feetPosition.above();
		BlockState support = client.level.getBlockState(supportPosition);
		return client.level.getFluidState(supportPosition).isEmpty()
				&& !support.getCollisionShape(client.level, supportPosition).isEmpty()
				&& client.level.getBlockState(feetPosition)
						.getCollisionShape(client.level, feetPosition)
						.isEmpty()
				&& client.level.getBlockState(headPosition)
						.getCollisionShape(client.level, headPosition)
						.isEmpty();
	}

	private List<BlockPos> buildPath(
			BlockPos start,
			BlockPos goal,
			Map<BlockPos, BlockPos> previous
	) {
		List<BlockPos> fullPath = new ArrayList<>();
		BlockPos current = goal;
		while (!current.equals(start)) {
			fullPath.add(current);
			current = previous.get(current);
			if (current == null) {
				return List.of();
			}
		}
		java.util.Collections.reverse(fullPath);
		if (fullPath.size() < 3) {
			return List.copyOf(fullPath);
		}

		List<BlockPos> path = new ArrayList<>();
		int previousDx = fullPath.getFirst().getX() - start.getX();
		int previousDz = fullPath.getFirst().getZ() - start.getZ();
		for (int index = 1; index < fullPath.size(); index++) {
			BlockPos prior = fullPath.get(index - 1);
			BlockPos next = fullPath.get(index);
			int dx = next.getX() - prior.getX();
			int dz = next.getZ() - prior.getZ();
			if (dx != previousDx || dz != previousDz) {
				path.add(prior);
				previousDx = dx;
				previousDz = dz;
			}
		}
		path.add(fullPath.getLast());
		return List.copyOf(path);
	}

	private void approachVillager(Minecraft client) {
		if (activeVillager == null
				|| client.gameMode == null
				|| !(client.player.containerMenu instanceof InventoryMenu)) {
			beginCooldown(client);
			return;
		}

		if (!client.mouseHandler.isMouseGrabbed()) {
			stopAutomatedMovement(client);
			return;
		}

		if (!activeVillager.isAlive()
				|| client.player.distanceToSqr(activeVillager) > NAVIGATION_RADIUS_SQUARED) {
			beginCooldown(client);
			return;
		}

		if (canInteractWithVillager(client, activeVillager)) {
			stopAutomatedMovement(client);
			faceVillager(client, activeVillager);
			client.gameMode.interact(
					client.player,
					activeVillager,
					new EntityHitResult(activeVillager),
					InteractionHand.MAIN_HAND
			);
			state = TradeState.WAITING_FOR_SCREEN;
			waitTicks = 0;
			return;
		}

		if (activePathIndex >= activePath.size() || client.player.horizontalCollision) {
			skipUnreachableVillager(client);
			return;
		}

		BlockPos waypoint = activePath.get(activePathIndex);
		if (!isWalkablePosition(client, waypoint)) {
			skipUnreachableVillager(client);
			return;
		}
		if (moveToWaypoint(client, waypoint)) {
			activePathIndex++;
			return;
		}
	}

	private boolean moveToWaypoint(Minecraft client, BlockPos waypoint) {
		double waypointX = waypoint.getX() + 0.5;
		double waypointZ = waypoint.getZ() + 0.5;
		double distanceToWaypoint = Math.hypot(
				client.player.getX() - waypointX,
				client.player.getZ() - waypointZ
		);
		if (distanceToWaypoint < 0.25) {
			stopAutomatedMovement(client);
			return true;
		}

		facePosition(client, waypointX, waypointZ);
		client.options.keyUp.setDown(true);
		client.options.keySprint.setDown(distanceToWaypoint > 4.0);
		return false;
	}

	private void stopAutomatedMovement(Minecraft client) {
		client.options.keyUp.setDown(false);
		client.options.keySprint.setDown(false);
	}

	private boolean canInteractWithVillager(Minecraft client, Villager villager) {
		return client.player.distanceToSqr(villager) <= VILLAGER_INTERACTION_DISTANCE_SQUARED
				&& hasClearPathFrom(client, client.player.getEyePosition(), villager.getEyePosition());
	}

	private boolean hasClearPathFrom(Minecraft client, Vec3 from, Vec3 to) {
		return client.level.clip(new ClipContext(
				from,
				to,
				ClipContext.Block.COLLIDER,
				ClipContext.Fluid.NONE,
				client.player
		)).getType() == HitResult.Type.MISS;
	}

	private void faceVillager(Minecraft client, Villager villager) {
		facePosition(client, villager.getX(), villager.getZ());
		double deltaY = villager.getEyeY() - client.player.getEyeY();
		double horizontalDistance = Math.hypot(
				villager.getX() - client.player.getX(),
				villager.getZ() - client.player.getZ()
		);
		client.player.setXRot((float) -Math.toDegrees(Math.atan2(deltaY, horizontalDistance)));
	}

	private void facePosition(Minecraft client, double targetX, double targetZ) {
		double deltaX = targetX - client.player.getX();
		double deltaZ = targetZ - client.player.getZ();
		client.player.setYRot((float) (Math.toDegrees(Math.atan2(deltaZ, deltaX)) - 90.0));
		client.player.setXRot(0.0F);
	}

	private void skipUnreachableVillager(Minecraft client) {
		stopAutomatedMovement(client);
		client.player.sendSystemMessage(Component.translatable(
				"message.villager_auto_trader.unreachable_villager"
		));
		beginCooldown(client);
	}

	private void waitForMerchantScreen(Minecraft client) {
		if (client.player.containerMenu instanceof MerchantMenu menu) {
			activeMenu = menu;
			if (menu.getOffers().isEmpty()) {
				if (++waitTicks > MAX_OPEN_TICKS) {
					finishVillager(client);
				}
				return;
			}

			int offerIndex = findAvailableOffer(menu, client.player.getInventory());
			if (offerIndex < 0) {
				if (!tradeHintSent) {
					client.player.sendSystemMessage(
							Component.translatable("message.villager_auto_trader.no_matching_trade")
					);
					tradeHintSent = true;
				}
				finishVillager(client);
				return;
			}

			selectOffer(client, menu, offerIndex);
			return;
		}

		if (++waitTicks > MAX_OPEN_TICKS) {
			beginCooldown(client);
		}
	}

	private int findAvailableOffer(MerchantMenu menu, Inventory inventory) {
		for (int index = 0; index < menu.getOffers().size(); index++) {
			MerchantOffer offer = menu.getOffers().get(index);
			ItemStack costA = offer.getCostA();
			ItemStack costB = offer.getCostB();

			if (!matchesAcceptedTrade(menu, offer)
					|| offer.isOutOfStock()
					|| !hasEnoughPayment(inventory, costA, costB)) {
				continue;
			}

			return index;
		}

		return -1;
	}

	private void executeTrade(Minecraft client) {
		if (client.player.containerMenu != activeMenu || client.gameMode == null) {
			beginCooldown(client);
			return;
		}

		if (!activeMenu.getSlot(TRADE_RESULT_SLOT).getItem().isEmpty()) {
			ItemStack result = activeMenu.getSlot(TRADE_RESULT_SLOT).getItem();
			if (!canFitInPlayerInventory(client.player.getInventory(), result)) {
				pauseForFullInventory(client);
				return;
			}
			client.gameMode.handleContainerInput(
					activeMenu.containerId,
					TRADE_RESULT_SLOT,
					0,
					ContainerInput.QUICK_MOVE,
					client.player
			);
			refillAttempted = false;
			waitTicks = 0;
			return;
		}

		if (!refillAttempted) {
			int nextOfferIndex;
			if (activeTradeRules.size() == 1) {
				MerchantOffer offer = activeOfferIndex < 0 || activeOfferIndex >= activeMenu.getOffers().size()
						? null
						: activeMenu.getOffers().get(activeOfferIndex);
				if (offer == null || offer.isOutOfStock()) {
					finishVillager(client);
					return;
				}
				nextOfferIndex = activeOfferIndex;
			} else {
				nextOfferIndex = findAvailableOffer(activeMenu, client.player.getInventory());
				if (nextOfferIndex < 0) {
					if (++waitTicks > settings.closeDelayTicks()) {
						finishVillager(client);
					}
					return;
				}
			}

			selectOffer(client, activeMenu, nextOfferIndex);
			return;
		}

		if (++waitTicks > settings.closeDelayTicks()) {
			finishVillager(client);
		}
	}

	private void finishVillager(Minecraft client) {
		if (client.player != null && client.player.containerMenu instanceof MerchantMenu) {
			client.player.closeContainer();
		}
		beginCooldown(client);
	}

	private void beginCooldown(Minecraft client) {
		stopAutomatedMovement(client);
		activeMenu = null;
		activeVillager = null;
		activePath = List.of();
		activePathIndex = 0;
		activeOfferIndex = -1;
		refillAttempted = false;
		waitTicks = settings.delayTicks();
		state = TradeState.COOLDOWN;
	}

	private void waitForNextVillager() {
		if (--waitTicks <= 0) {
			state = TradeState.SEEKING;
		}
	}

	private void selectOffer(Minecraft client, MerchantMenu menu, int offerIndex) {
		activeOfferIndex = offerIndex;
		refillAttempted = true;
		menu.setSelectionHint(offerIndex);
		menu.tryMoveItems(offerIndex);
		if (client.getConnection() == null) {
			finishVillager(client);
			return;
		}
		client.getConnection().send(new ServerboundSelectTradePacket(offerIndex));
		state = TradeState.TRADING;
		waitTicks = 0;
	}

	private boolean matchesAcceptedTrade(MerchantMenu menu, MerchantOffer offer) {
		ItemStack cost = offer.getCostA();
		ItemStack secondaryCost = offer.getCostB();
		ItemStack result = offer.getResult();
		String professionId = activeVillager == null ? null : professionId(activeVillager);

		for (TradeRule rule : activeTradeRules) {
			if ((rule.villagerType() == VillagerTypeFilter.ANY
					|| rule.villagerType().id().equals(professionId))
					&& rule.isConfigured()
					&& cost.is(rule.input())
					&& (rule.secondaryInput() == null
							? secondaryCost.isEmpty()
							: secondaryCost.is(rule.secondaryInput()))
					&& result.is(rule.output())) {
				if (rule.enchantmentId().isBlank() || matchesEnchantment(result, rule)) {
					return true;
				}
			}
		}
		return false;
	}

	private String professionId(Villager villager) {
		VillagerProfession profession = villager.getVillagerData().profession().value();
		return BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession).getPath();
	}

	private boolean matchesEnchantment(ItemStack result, TradeRule rule) {
		if (!result.is(net.minecraft.world.item.Items.ENCHANTED_BOOK)) {
			return false;
		}
		ItemEnchantments enchantments = result.get(DataComponents.STORED_ENCHANTMENTS);
		if (enchantments == null) {
			return false;
		}
		Identifier expectedId = Identifier.tryParse(rule.enchantmentId());
		if (expectedId == null) {
			return false;
		}
		for (var entry : enchantments.entrySet()) {
			Identifier enchantmentId = entry.getKey().unwrapKey()
					.map(key -> key.identifier())
					.orElse(null);
			if (expectedId.equals(enchantmentId) && entry.getIntValue() == rule.enchantmentLevel()) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasEnoughPayment(Inventory inventory, ItemStack costA, ItemStack costB) {
		if (costB.isEmpty()) {
			return countItem(inventory, costA.getItem()) >= costA.getCount();
		}
		if (costA.is(costB.getItem())) {
			return countItem(inventory, costA.getItem()) >= costA.getCount() + costB.getCount();
		}
		return countItem(inventory, costA.getItem()) >= costA.getCount()
				&& countItem(inventory, costB.getItem()) >= costB.getCount();
	}

	private static int countItem(Inventory inventory, Item item) {
		int count = 0;
		for (int slot = 0; slot < Math.min(36, inventory.getContainerSize()); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (stack.is(item)) {
				count += stack.getCount();
			}
		}
		return count;
	}

	private static boolean canFitInPlayerInventory(Inventory inventory, ItemStack result) {
		int remaining = result.getCount();
		int maxStackSize = result.getOrDefault(
				DataComponents.MAX_STACK_SIZE,
				result.getItem().getDefaultMaxStackSize()
		);
		for (int slot = 0; slot < Math.min(36, inventory.getContainerSize()); slot++) {
			ItemStack existing = inventory.getItem(slot);
			if (existing.isEmpty()) {
				remaining -= maxStackSize;
			} else if (ItemStack.isSameItemSameComponents(existing, result)) {
				int existingMaxStackSize = existing.getOrDefault(
						DataComponents.MAX_STACK_SIZE,
						existing.getItem().getDefaultMaxStackSize()
				);
				remaining -= Math.max(0, existingMaxStackSize - existing.getCount());
			}
			if (remaining <= 0) {
				return true;
			}
		}
		return false;
	}

	private enum TradeState {
		STOPPED,
		SEEKING,
		APPROACHING,
		ROUTE_APPROACHING,
		WAITING_FOR_SCREEN,
		TRADING,
		COOLDOWN,
		PAUSED_FOR_INVENTORY
	}

}
