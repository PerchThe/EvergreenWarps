# EvergreenWarps

Custom Evergreen player warps plugin built for Paper 26.x (Java 25), replacing Olzie's PlayerWarps with:

- **Evergreen Chest GUIs**: Category Hub (`/w`) with 7 sponsor slots & server shortcuts, plus Paginated Warp Browser (All, Category, My Warps, Favourites, Visited History, Search) with sorting.
- **Paper 26.3 Native Dialogs**: Manage Warp hub, live-preview Description Editor, 2×2 Category Picker (`/categorizewarp`), Search, 1–5★ Ratings (blocking banned players), Passwords, Entry Fees, Bans, Whitelist, Ownership Transfer, Sponsor Picker, and Delete Confirmations.
- **Warp-Aware Command Routing**: `/w`, `/pw`, `/pwarp`, `/warps`, `/playerwarps` — warps named `tags`, `ban`, `rate`, etc. never collide with subcommands.
- **Public ServicesManager API & Events**: `EvergreenWarpsAPI` (`findNearestWarp`, `teleportPlayer`, etc.) for `EvergreenShopFinder` and `PrettyMap`.
- **SQLite WAL Storage & Zero-Data-Loss Migrator**: Read-only import from `plugins/PlayerWarps/data/database.db` via `/w admin migrate-playerwarps confirm` or standalone offline CLI.

## Building Locally

```bash
JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-26.jdk/Contents/Home gradle shadowJar
```

Output JAR: `build/libs/EvergreenWarps-1.0.0.jar`

## Offline Migration Verification

```bash
java -cp build/libs/EvergreenWarps-1.0.0.jar:<sqlite-jdbc.jar> \
  ever.green.warps.migration.PlayerWarpsMigrator \
  /path/to/PlayerWarps/data/database.db \
  /path/to/output/warps.db
```
