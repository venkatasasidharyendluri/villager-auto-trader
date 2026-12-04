package dev.sasi.villagerautotrader;

import java.util.Optional;

enum VillagerTypeFilter {
	ANY("any"),
	FARMER("farmer"),
	BUTCHER("butcher"),
	MASON("mason"),
	LIBRARIAN("librarian"),
	CLERIC("cleric"),
	FLETCHER("fletcher"),
	FISHERMAN("fisherman"),
	SHEPHERD("shepherd"),
	ARMORER("armorer"),
	TOOLSMITH("toolsmith"),
	WEAPONSMITH("weaponsmith"),
	LEATHERWORKER("leatherworker"),
	CARTOGRAPHER("cartographer"),
	NITWIT("nitwit");

	private final String id;

	VillagerTypeFilter(String id) {
		this.id = id;
	}

	String id() {
		return id;
	}

	String translationKey() {
		return "villager_type.villager_auto_trader." + id;
	}

	VillagerTypeFilter next() {
		VillagerTypeFilter[] values = values();
		return values[(ordinal() + 1) % values.length];
	}

	static Optional<VillagerTypeFilter> findById(String id) {
		for (VillagerTypeFilter type : values()) {
			if (type.id.equals(id)) {
				return Optional.of(type);
			}
		}
		return Optional.empty();
	}
}
