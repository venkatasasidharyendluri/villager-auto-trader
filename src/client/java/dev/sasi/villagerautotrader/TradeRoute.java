package dev.sasi.villagerautotrader;

import java.util.List;

record TradeRoute(String id, String name, List<TradeRule> tradeRules, List<Point> points) {
	TradeRoute {
		tradeRules = List.copyOf(tradeRules);
		points = List.copyOf(points);
	}

	TradeRoute withName(String name) {
		return new TradeRoute(id, name, tradeRules, points);
	}

	TradeRoute withTradeRules(List<TradeRule> tradeRules) {
		return new TradeRoute(id, name, tradeRules, points);
	}

	TradeRoute withPoints(List<Point> points) {
		return new TradeRoute(id, name, tradeRules, points);
	}

	record Point(int x, int y, int z, float yaw) {
	}
}
