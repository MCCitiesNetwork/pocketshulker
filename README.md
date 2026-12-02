# PocketShulker

Open a shulker box straight from your hand: hold it and right-click the air. Put things in, take
things out, close it, and the box keeps what you left in it. Right-clicking a block still places
the box as usual.

Paper 26.3 only.

## Why it cannot duplicate items

While a box is open, the item in your hand is empty, and its contents exist only in the open
window. When the window closes, for whatever reason, the contents go back into that box exactly
once. A copy of the open window is also kept in your player data, which is saved together with
your inventory, so a server crash rolls both back to the same moment.

The design and its reasoning are in
[docs/superpowers/specs/2026-12-02-pocketshulker-design.md](docs/superpowers/specs/2026-12-02-pocketshulker-design.md).

## Permissions

| Node | Default | Allows |
| --- | --- | --- |
| `pocketshulker.use` | everyone | Opening a shulker box by right-clicking the air with it |

There is no configuration and there are no commands.

Locked boxes, boxes with an unrolled loot table, stacks of boxes, and boxes holding items past
their 27th slot do not open from the hand. A player can open a box at most once every half
second.

## Performance

A player without a box open costs nothing. Holding a box open costs nothing until something in
it moves, and then only the slots that changed are saved. Measured with 150 players constantly
opening boxes, moving items and closing them: no more server time per box opened than the same
players using placed shulker boxes (in three runs, about half as much).

## Testing

Every way of duplicating items found in other plugins' bug fixes, hacked clients and the Paper
and Minecraft bug trackers is a live test against a real server, driven by bots. Each test
counts its items before and after.

## Building

```bash
./gradlew build
```

The jar is `build/libs/PocketShulker-<version>.jar`. It needs Java 25.

## Licence

GPL-3.0. See [LICENSE](LICENSE).
