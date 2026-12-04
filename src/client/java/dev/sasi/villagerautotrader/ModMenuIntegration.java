package dev.sasi.villagerautotrader;

import java.util.Objects;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

public final class ModMenuIntegration implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return parent -> new TraderSettingsScreen(
				parent,
				Objects.requireNonNull(VillagerAutoTraderClient.settings(), "Trader settings not initialized")
		);
	}
}
