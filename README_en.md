# Carpet ACG Addition

[中文](README.md) · [Building](BUILD.md) · [Reporting issues](CONTRIBUTING.md) · [Credits](NOTICE.md)

A Fabric Carpet extension for Minecraft Java Edition. It automates villager trades, controls fake player chunk loading, monitors world eater sweepers and adds optional instant glass breaking.

**1.8.1.2 testing candidate.** The [version matrix](BUILD.md#versions) covers 18 game versions. Back up your world and try a copy first. Install Fabric Loader, Fabric API, [Carpet](https://github.com/gnembon/fabric-carpet) and exactly one matching ACG JAR. Install it on the server and on clients that use the trade list or client-side selection suggestions.

## First trade

Run `/carpet list acg`. Enable `/carpet listCommands ops` and `/carpet playerTrade ops`. In `/tradelist`, select what the villager **sells**. Give a survival fake player the payment items and face the villager. With Alex already spawned, run these commands in order.

```mcfunction
/player Alex tradeitem
/player Alex use once
```

Use `use continuous` for repeated interactions and `/player Alex stop` to stop actions. Collect dropped purchases and leave inventory space for returned payments. The list is shared within the world.

## Other features

- Enable `fakePlayerLoad` for `/player Alex load 0` through `31`. Omit the number to inspect the radius or use `default` to reset it. Radius zero still ticks the center. Movement may briefly outpace loading. Disabling the rule clears overrides.
- Enable `worldEater` and run `/WorldEater Learn 1 <x1> <y1> <z1> <x2> <y2> <z2> [sampleY]` before starting the machine. Include both stations, bombers and the full descent. Check `/WorldEater List` after launch. IDs range from 1 to 99. Learn, List and Clear require admin permissions. Anyone can use Help and `/WorldEater Faults [page]` while enabled. Inspect the machine before repairs. The default `worldEaterStuckSeconds` is 60.
- Keep `worldEaterQQ` restricted to trusted operators or set it to false. Optional notifications send alert data, potentially including coordinates, to Qmsg. See `/WorldEaterQQ Help` before configuring it.
- Enable `stricterInstantGlassBreaking` for instant glass and pane breaking with Haste II or higher and an Efficiency V diamond or netherite axe.

Trade lists, monitor state and optional Qmsg credentials live in the world directory. Keep `carpetacg-qmsg.json`, command history, personal data and complete logs private. See [MIT](LICENSE) and [third-party notices](NOTICE.md).
