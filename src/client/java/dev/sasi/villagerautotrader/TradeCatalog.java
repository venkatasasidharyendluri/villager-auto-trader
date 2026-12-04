package dev.sasi.villagerautotrader;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.trading.TradeSet;
import net.minecraft.world.item.trading.VillagerTrade;

final class TradeCatalog {
	private static final Logger LOGGER = LoggerFactory.getLogger("Villager Auto Trader");
	private static final List<VanillaOffer> VANILLA_OFFERS = loadVanillaOffers();

	private TradeCatalog() {
	}

	static List<TradeCandidate> offers(ClientLevel level, VillagerTypeFilter profession) {
		Optional<Registry<TradeSet>> tradeRegistry = level.registryAccess().lookup(Registries.TRADE_SET);
		Optional<Registry<Enchantment>> enchantmentRegistry =
				level.registryAccess().lookup(Registries.ENCHANTMENT);
		if (tradeRegistry.isEmpty() || enchantmentRegistry.isEmpty()) {
			LOGGER.debug("World does not expose villager trade registries; using bundled vanilla offers");
			return bundledOffers(profession);
		}

		List<TradeCandidate> dynamicOffers = dynamicOffers(
				level,
				profession,
				tradeRegistry.get(),
				enchantmentRegistry.get()
		);
		return dynamicOffers.isEmpty() ? bundledOffers(profession) : dynamicOffers;
	}

	private static List<TradeCandidate> dynamicOffers(
			ClientLevel level,
			VillagerTypeFilter profession,
			Registry<TradeSet> tradeSets,
			Registry<Enchantment> enchantments
	) {
		RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, level.registryAccess());
		List<TradeCandidate> candidates = new ArrayList<>();
		Set<SourceOffer> seenRules = new HashSet<>();

		for (VillagerTypeFilter type : VillagerTypeFilter.values()) {
			if (type == VillagerTypeFilter.ANY
					|| profession != VillagerTypeFilter.ANY && profession != type) {
				continue;
			}

			for (int levelNumber = 1; levelNumber <= 5; levelNumber++) {
				Identifier tradeSetId = Identifier.tryParse(type.id() + "/level_" + levelNumber);
				if (tradeSetId == null) {
					continue;
				}

				TradeSet tradeSet = tradeSets.getOptional(tradeSetId).orElse(null);
				if (tradeSet == null) {
					continue;
				}

				for (Holder<VillagerTrade> holder : tradeSet.trades()) {
					JsonElement encoded = VillagerTrade.CODEC
							.encodeStart(ops, holder.value())
							.result()
							.orElse(null);
					if (encoded == null || !encoded.isJsonObject()) {
						String tradeId = holder.unwrapKey()
								.map(key -> key.identifier().toString())
								.orElse("unknown");
						LOGGER.warn("Skipping unreadable villager trade {}", tradeId);
						continue;
					}

					JsonObject tradeJson = encoded.getAsJsonObject();
					Item input = readItem(tradeJson.getAsJsonObject("wants"), "id");
					Item secondaryInput = readItem(tradeJson.getAsJsonObject("additional_wants"), "id");
					Item output = readItem(tradeJson.getAsJsonObject("gives"), "id");
					if (input == null || output == null) {
						continue;
					}

					List<EnchantFilter> filters = enchantFilters(
							output,
							tradeJson.get("given_item_modifier"),
							enchantments
					);
					for (EnchantFilter filter : filters) {
						TradeRule rule = new TradeRule(
								profession == VillagerTypeFilter.ANY ? VillagerTypeFilter.ANY : type,
								input,
								secondaryInput,
								output,
								filter.id(),
								filter.level()
						);
						if (seenRules.add(new SourceOffer(type, rule))) {
							Component offerLabel = label(rule);
							if (profession == VillagerTypeFilter.ANY) {
								offerLabel = Component.translatable(
										"screen.villager_auto_trader.profession_offer",
										Component.translatable(type.translationKey()),
										offerLabel
								);
							}
							candidates.add(new TradeCandidate(
									rule,
									type,
									offerLabel,
									searchText(rule, type)
							));
						}
					}
				}
			}
		}

		candidates.sort(Comparator.comparing(TradeCandidate::searchText));
		return List.copyOf(candidates);
	}

	private static List<TradeCandidate> bundledOffers(VillagerTypeFilter profession) {
		List<TradeCandidate> candidates = new ArrayList<>();
		for (VanillaOffer offer : VANILLA_OFFERS) {
			Optional<VillagerTypeFilter> sourceType = VillagerTypeFilter.findById(offer.profession());
			if (sourceType.isEmpty()
					|| profession != VillagerTypeFilter.ANY && sourceType.get() != profession) {
				continue;
			}

			Item input = readItem(offer.input());
			Item secondaryInput = readItem(offer.secondaryInput());
			Item output = readItem(offer.output());
			if (input == null || output == null || offer.secondaryInput() != null && secondaryInput == null) {
				continue;
			}

			List<EnchantFilter> filters = new ArrayList<>();
			if (offer.anyEnchantment()) {
				filters.add(new EnchantFilter("", 0));
			}
			for (EnchantRange enchantment : offer.enchantments()) {
				for (int level = enchantment.minimumLevel(); level <= enchantment.maximumLevel(); level++) {
					filters.add(new EnchantFilter(enchantment.id(), level));
				}
			}
			if (filters.isEmpty()) {
				filters.add(new EnchantFilter("", 0));
			}

			for (EnchantFilter filter : filters) {
				TradeRule rule = new TradeRule(
						profession == VillagerTypeFilter.ANY ? VillagerTypeFilter.ANY : sourceType.get(),
						input,
						secondaryInput,
						output,
						filter.id(),
						filter.level()
				);
				Component offerLabel = label(rule);
				if (profession == VillagerTypeFilter.ANY) {
					offerLabel = Component.translatable(
							"screen.villager_auto_trader.profession_offer",
							Component.translatable(sourceType.get().translationKey()),
							offerLabel
					);
				}
				candidates.add(new TradeCandidate(
						rule,
						sourceType.get(),
						offerLabel,
						searchText(rule, sourceType.get())
				));
			}
		}
		return List.copyOf(candidates);
	}

	static Component label(TradeRule rule) {
		if (!rule.isConfigured()) {
			return Component.translatable("screen.villager_auto_trader.choose_offer");
		}

		Component give = Component.translatable(rule.input().getDescriptionId());
		if (rule.secondaryInput() != null) {
			give = Component.translatable(
					"screen.villager_auto_trader.cost_pair",
					give,
					Component.translatable(rule.secondaryInput().getDescriptionId())
			);
		}

		Component take = Component.translatable(rule.output().getDescriptionId());
		if (!rule.enchantmentId().isBlank()) {
			Identifier enchantmentId = Identifier.tryParse(rule.enchantmentId());
			if (enchantmentId != null) {
				Registry<Enchantment> enchantments = net.minecraft.client.Minecraft.getInstance().level == null
						? null
						: net.minecraft.client.Minecraft.getInstance().level.registryAccess()
								.lookup(Registries.ENCHANTMENT)
								.orElse(null);
				Holder<Enchantment> enchantment = enchantments == null
						? null
						: enchantments.get(enchantmentId).map(holder -> holder).orElse(null);
				Component enchantmentName;
				if (enchantment != null) {
					enchantmentName = Enchantment.getFullname(enchantment, rule.enchantmentLevel());
				} else {
					String descriptionKey = "enchantment." + enchantmentId.getNamespace()
							+ "." + enchantmentId.getPath().replace('/', '.');
					enchantmentName = Component.translatable(
							"screen.villager_auto_trader.enchantment_with_level",
							Component.translatable(descriptionKey),
							Component.translatable("enchantment.level." + rule.enchantmentLevel())
					);
				}
				if (!enchantmentName.getString().isBlank()) {
					take = Component.translatable(
							"screen.villager_auto_trader.enchanted_output",
							take,
							enchantmentName
					);
				}
			}
		}

		return Component.translatable("screen.villager_auto_trader.offer", give, take);
	}

	private static String searchText(TradeRule rule, VillagerTypeFilter sourceType) {
		return sourceType.id() + " "
				+ builtInItemId(rule.input()) + " "
				+ (rule.secondaryInput() == null ? "" : builtInItemId(rule.secondaryInput()) + " ")
				+ builtInItemId(rule.output()) + " "
				+ rule.enchantmentId() + " "
				+ label(rule).getString().toLowerCase(java.util.Locale.ROOT);
	}

	private static String builtInItemId(Item item) {
		return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
	}

	private static Item readItem(JsonObject json, String key) {
		if (json == null) {
			return null;
		}
		JsonElement id = json.get(key);
		if (id == null || !id.isJsonPrimitive()) {
			return null;
		}
		Identifier identifier = Identifier.tryParse(id.getAsString());
		return identifier == null
				? null
				: net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(identifier).orElse(null);
	}

	private static Item readItem(String id) {
		if (id == null) {
			return null;
		}
		Identifier identifier = Identifier.tryParse(id);
		return identifier == null
				? null
				: net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(identifier).orElse(null);
	}

	private static List<VanillaOffer> loadVanillaOffers() {
		try (InputStream stream = TradeCatalog.class.getResourceAsStream(
				"/assets/villager_auto_trader/vanilla_trades.json"
		)) {
			if (stream == null) {
				LOGGER.error("Bundled vanilla villager trade catalog is missing");
				return List.of();
			}
			try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
				JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
				List<VanillaOffer> offers = new ArrayList<>();
				for (JsonElement element : root.getAsJsonArray("offers")) {
					JsonObject json = element.getAsJsonObject();
					List<EnchantRange> enchantments = new ArrayList<>();
					if (json.has("enchantments")) {
						for (JsonElement enchantment : json.getAsJsonArray("enchantments")) {
							var values = enchantment.getAsJsonArray();
							enchantments.add(new EnchantRange(
									values.get(0).getAsString(),
									values.get(1).getAsInt(),
									values.get(2).getAsInt()
							));
						}
					}
					offers.add(new VanillaOffer(
							json.get("profession").getAsString(),
							json.get("input").getAsString(),
							json.has("input2") && !json.get("input2").isJsonNull()
									? json.get("input2").getAsString()
									: null,
							json.get("output").getAsString(),
							json.has("anyEnchantment") && json.get("anyEnchantment").getAsBoolean(),
							List.copyOf(enchantments)
					));
				}
				return List.copyOf(offers);
			}
		} catch (IOException exception) {
			LOGGER.error("Could not read bundled vanilla villager trade catalog", exception);
			return List.of();
		}
	}

	private static List<EnchantFilter> enchantFilters(
			Item output,
			JsonElement modifier,
			Registry<Enchantment> enchantments
	) {
		if (output != Items.ENCHANTED_BOOK || modifier == null) {
			return List.of(new EnchantFilter("", 0));
		}

		List<JsonObject> objects = new ArrayList<>();
		collectObjects(modifier, objects);
		List<EnchantFilter> fixedFilters = new ArrayList<>();
		boolean randomized = false;
		Set<Identifier> possibleEnchantments = new HashSet<>();

		for (JsonObject object : objects) {
			String type = object.has("type") ? object.get("type").getAsString() : "";
			if (type.endsWith(":set_enchantments") && object.has("enchantments")
					&& object.get("enchantments").isJsonObject()) {
				for (var entry : object.getAsJsonObject("enchantments").entrySet()) {
					if (!entry.getValue().isJsonPrimitive()
							|| !entry.getValue().getAsJsonPrimitive().isNumber()) {
						continue;
					}
					Identifier id = Identifier.tryParse(entry.getKey());
					if (id != null && enchantments.getOptional(id).isPresent()) {
						fixedFilters.add(new EnchantFilter(id.toString(), entry.getValue().getAsInt()));
					}
				}
			}

			if (type.endsWith(":enchant_randomly") || type.endsWith(":enchant_with_levels")) {
				randomized = true;
				collectEnchantments(object.get("options"), enchantments, possibleEnchantments);
			}
		}

		if (!fixedFilters.isEmpty()) {
			return List.copyOf(fixedFilters);
		}
		if (!randomized) {
			return List.of(new EnchantFilter("", 0));
		}

		if (possibleEnchantments.isEmpty()) {
			possibleEnchantments.addAll(enchantments.keySet());
		}

		List<EnchantFilter> filters = new ArrayList<>();
		filters.add(new EnchantFilter("", 0));
		for (Identifier id : possibleEnchantments) {
			Enchantment enchantment = enchantments.getOptional(id).orElse(null);
			if (enchantment == null) {
				continue;
			}
			for (int level = 1; level <= enchantment.getMaxLevel(); level++) {
				filters.add(new EnchantFilter(id.toString(), level));
			}
		}
		return List.copyOf(filters);
	}

	private static void collectEnchantments(
			JsonElement options,
			Registry<Enchantment> enchantments,
			Set<Identifier> possibleEnchantments
	) {
		if (options == null) {
			return;
		}
		if (options.isJsonArray()) {
			for (JsonElement option : options.getAsJsonArray()) {
				collectEnchantments(option, enchantments, possibleEnchantments);
			}
			return;
		}
		if (!options.isJsonPrimitive()) {
			return;
		}

		String option = options.getAsString();
		if (option.startsWith("#")) {
			Identifier tagId = Identifier.tryParse(option.substring(1));
			if (tagId != null) {
				for (Holder<Enchantment> holder : enchantments.getTagOrEmpty(
						TagKey.create(Registries.ENCHANTMENT, tagId)
				)) {
					holder.unwrapKey().ifPresent(key -> possibleEnchantments.add(key.identifier()));
				}
			}
			return;
		}

		Identifier id = Identifier.tryParse(option);
		if (id != null && enchantments.getOptional(id).isPresent()) {
			possibleEnchantments.add(id);
		}
	}

	private static void collectObjects(JsonElement element, List<JsonObject> objects) {
		if (element.isJsonArray()) {
			JsonArray array = element.getAsJsonArray();
			for (JsonElement child : array) {
				collectObjects(child, objects);
			}
		} else if (element.isJsonObject()) {
			JsonObject object = element.getAsJsonObject();
			objects.add(object);
			for (JsonElement child : object.asMap().values()) {
				collectObjects(child, objects);
			}
		}
	}

	private record EnchantFilter(String id, int level) {
	}

	private record SourceOffer(VillagerTypeFilter profession, TradeRule rule) {
	}

	private record EnchantRange(String id, int minimumLevel, int maximumLevel) {
	}

	private record VanillaOffer(
			String profession,
			String input,
			String secondaryInput,
			String output,
			boolean anyEnchantment,
			List<EnchantRange> enchantments
	) {
	}
}
