package dev.sasi.villagerautotrader;

import java.util.List;

record TradeRoute(String id, String name, List<TradeRule> tradeRules, List<Point> points, boolean autoWalk) {
	TradeRoute {
		tradeRules = List.copyOf(tradeRules);
		points = List.copyOf(points);
	}

	TradeRoute withName(String name) {
		return new TradeRoute(id, name, tradeRules, points, autoWalk);
	}

	TradeRoute withTradeRules(List<TradeRule> tradeRules) {
		return new TradeRoute(id, name, tradeRules, points, autoWalk);
	}

	TradeRoute withPoints(List<Point> points) {
		return new TradeRoute(id, name, tradeRules, points, autoWalk);
	}

	TradeRoute withAutoWalk(boolean autoWalk) {
		return new TradeRoute(id, name, tradeRules, points, autoWalk);
	}

	record Point(int x, int y, int z, float yaw) {
	}
}
