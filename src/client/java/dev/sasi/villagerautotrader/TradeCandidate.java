package dev.sasi.villagerautotrader;

import net.minecraft.network.chat.Component;

record TradeCandidate(TradeRule rule, VillagerTypeFilter sourceType, Component label, String searchText) {
}
