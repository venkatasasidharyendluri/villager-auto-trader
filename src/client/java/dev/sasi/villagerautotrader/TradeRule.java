package dev.sasi.villagerautotrader;

import net.minecraft.world.item.Item;

record TradeRule(
		VillagerTypeFilter villagerType,
		Item input,
		Item secondaryInput,
		Item output,
		String enchantmentId,
		int enchantmentLevel
) {
	TradeRule {
		enchantmentId = enchantmentId == null ? "" : enchantmentId;
		if (enchantmentId.isBlank()) {
			enchantmentLevel = 0;
		}
	}

	TradeRule(VillagerTypeFilter villagerType, Item input, Item output) {
		this(villagerType, input, null, output, "", 0);
	}

	static TradeRule empty(VillagerTypeFilter villagerType) {
		return new TradeRule(villagerType, null, null, null, "", 0);
	}

	boolean isConfigured() {
		return input != null && output != null;
	}

	TradeRule withVillagerType(VillagerTypeFilter type) {
		return new TradeRule(type, input, secondaryInput, output, enchantmentId, enchantmentLevel);
	}

	boolean matchesSignature(TradeRule other) {
		return other != null
				&& input == other.input
				&& secondaryInput == other.secondaryInput
				&& output == other.output
				&& enchantmentId.equals(other.enchantmentId)
				&& enchantmentLevel == other.enchantmentLevel;
	}
}
