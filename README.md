# Villager Auto Trader

**Version 3.0.5** · By Sasi Chowdary

Client-side Fabric mod for Minecraft Java 26.3. Press the start key (default **G**, rebindable in **Options > Controls**) to open saved routes. Create named routes such as “apples” and “emeralds”; each route keeps its own trade rules and ordered points. Configure up to five rules by choosing from offers available to each villager profession. The offer picker does not list unrelated items; it includes both payment items when an offer requires two (for example, emeralds plus a book). Enchanted-book offers can be filtered by enchantment and level, such as **Unbreaking III**. It uses live trade data when available and includes a bundled catalog of Minecraft 26.3 vanilla offers for multiplayer clients that do not receive trade registries.

To create a route, enter a name and select **Create Route**. Configure its trades, then stand at each aisle position and select that route's **Add Point** button in the route list (or in the editor). Each point stores your position and facing direction. To move to the next position, close the route list, move, and reopen it. Each route can use **Auto Walk**, which follows its points and approaches matching villagers, or **Manual**, which behaves like v2: it only trades the villager you are aiming at and never moves you. Auto Walk sprints on long straight path segments and slows before corners and stops to make stall navigation quicker without losing precision. In Auto Walk mode, **Start Route** visits matching villagers within the configured search radius on both sides (assigning villagers to their nearest route point), then continues to the next point and loops until you press the hotkey again. Manual routes do not need points. Use **Remove Last Point** to correct a route, and **Delete** to remove one. Route names, trade rules, walking modes, and points are stored globally in `config/villager-auto-trader.properties` and are shared across worlds and servers.

For quick trading, choose **Configure Quick Trading** in the route list. The quick-trade mode searches loaded villagers within the configured radius and queues those whose profession matches a selected rule (or any villager when a rule uses **Any**). Face down the first row before starting: it visits that row in order, then proceeds row by row instead of choosing the nearest villager each time. It plans walking routes over flat, supported ground and can navigate around obstacles or through an open stall entrance. It does not jump or break/place blocks. If a villager is unreachable, it skips that villager and continues. When the current queue is empty, it searches for newly loaded matching villagers until you press the start key again to stop.

With one rule selected, it repeats that offer directly without rescanning other offers after each trade. With multiple rules, it selects any matching offer you can currently afford, so one trade can supply items (such as emeralds) for another selected offer. It refills payment slots from your inventory, including across stacks, and continues until no selected offer can trade or the offers are out of stock. If the selected trade's result cannot fit in your inventory, the mod pauses without taking the result or consuming the trade, closes the merchant screen, and keeps the current villager/route position. Clear inventory space, close your inventory, and press the trade hotkey to resume.

Open this mod's config screen from **Mod Menu** to set the global villager search radius (1-32 blocks, default 3), adjust the pause between villagers (0.5-10 seconds, default 1.5), and set how long it waits for a trade result after refilling (0.1-2 seconds, default 0.25). The search radius applies to automatic villager discovery and is shared by all routes; Manual mode only checks the aimed villager. Quick-trade rules, routes, radius, and timing are saved in `config/villager-auto-trader.properties`. Since routes are global, only start a route in the world and server where you recorded its points.

The mod matches the selected offer's payment items, result item, and optional enchantment, then uses the villager's actual quantities and stock. It does not break/place blocks or bypass server-side trade rules.

## Requirements

- Minecraft Java 26.3
- Fabric Loader 0.19.3 or newer
- Fabric API 0.153.1+26.3 or newer for Minecraft 26.3
- Java 25 to build and run the game

## Fabric API compatibility

The mod uses stable Fabric client tick and key-mapping APIs. The minimum supported API is 0.153.1+26.3; CI builds against that minimum, the project's current 0.167.0+26.3 version, and 0.168.0+26.3, the newest published API for Minecraft 26.3 at the time of this update. Future 26.3-compatible API releases are accepted by the mod metadata, and the CI matrix should be updated when new releases are published. Use Fabric API builds for Minecraft 26.3; API builds for a different Minecraft release are not compatible.

## Build

Run `./gradlew build`. The mod jar is created in `build/libs/`.

## License

Copyright (c) 2026 Sasi Chowdary. All rights reserved for original project materials. Third-party components retain their own license terms, including the Gradle wrapper.
