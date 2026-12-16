package dev.sasi.villagerautotrader;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.EntityHitResult;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;

public final class VillagerAutoTraderClient implements ClientModInitializer {
	private static final int MAX_OPEN_TICKS = 40;
	private static final int TRADE_RESULT_SLOT = 2;
	private static TraderSettings settings;

	private KeyMapping tradeKey;
	private final Set<UUID> visitedVillagers = new HashSet<>();
	private List<TradeRule> activeTradeRules = List.of();
	private TradeState state = TradeState.STOPPED;
	private int waitTicks;
	private MerchantMenu activeMenu;
	private Villager activeVillager;
	private int activeOfferIndex = -1;
	private boolean refillAttempted;
	private boolean tradeHintSent;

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
				client.setScreenAndShow(new TradeSetupScreen(
						null,
						settings,
						() -> startAutomation(client)
				));
			} else {
				stopAutomation(client, true);
			}
		}

		switch (state) {
			case SEEKING -> seekVillager(client);
			case WAITING_FOR_SCREEN -> waitForMerchantScreen(client);
			case TRADING -> executeTrade(client);
			case COOLDOWN -> waitForNextVillager();
			case STOPPED -> {
			}
		}
	}

	private void startAutomation(Minecraft client) {
		visitedVillagers.clear();
		activeTradeRules = settings.tradeRules();
		tradeHintSent = false;
		state = TradeState.SEEKING;
		client.player.sendSystemMessage(Component.translatable("message.villager_auto_trader.started"));
	}

	private void stopAutomation(Minecraft client, boolean notify) {
		boolean wasActive = state != TradeState.STOPPED;
		if (client.player != null && client.player.containerMenu instanceof MerchantMenu) {
			client.player.closeContainer();
		}
		state = TradeState.STOPPED;
		waitTicks = 0;
		activeMenu = null;
		activeVillager = null;
		activeOfferIndex = -1;
		activeTradeRules = List.of();
		refillAttempted = false;
		visitedVillagers.clear();
		if (notify && wasActive && client.player != null) {
			client.player.sendSystemMessage(Component.translatable("message.villager_auto_trader.stopped"));
		}
	}

	private void seekVillager(Minecraft client) {
		if (client.gameMode == null
				|| !(client.player.containerMenu instanceof InventoryMenu)
				|| !(client.hitResult instanceof EntityHitResult hit)
				|| !(hit.getEntity() instanceof Villager villager)
				|| visitedVillagers.contains(villager.getUUID())) {
			return;
		}

		visitedVillagers.add(villager.getUUID());
		activeVillager = villager;
		client.gameMode.interact(client.player, villager, hit, InteractionHand.MAIN_HAND);
		state = TradeState.WAITING_FOR_SCREEN;
		waitTicks = 0;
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
			beginCooldown();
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
			beginCooldown();
			return;
		}

		if (!activeMenu.getSlot(TRADE_RESULT_SLOT).getItem().isEmpty()) {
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
		beginCooldown();
	}

	private void beginCooldown() {
		activeMenu = null;
		activeVillager = null;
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
		String professionId = null;
		if (activeVillager != null) {
			VillagerProfession profession = activeVillager.getVillagerData().profession().value();
			professionId = BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession).getPath();
		}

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

	private enum TradeState {
		STOPPED,
		SEEKING,
		WAITING_FOR_SCREEN,
		TRADING,
		COOLDOWN
	}

}
