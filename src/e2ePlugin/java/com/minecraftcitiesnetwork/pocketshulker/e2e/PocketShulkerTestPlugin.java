package com.minecraftcitiesnetwork.pocketshulker.e2e;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.BundleContents;
import io.papermc.paper.datacomponent.item.ItemContainerContents;
import io.papermc.paper.datacomponent.item.WritableBookContent;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.BlockInventoryHolder;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Test-only hooks for PocketShulker's live-server tests. Every reply is one line of plain text,
 * read back over RCON by the specs.
 *
 * <p>The heart of it is {@code count}: how many items carrying a test's marker exist anywhere on
 * the server. A dupe test takes it before and after an action, and the two must be equal.
 */
public final class PocketShulkerTestPlugin extends JavaPlugin {

    private static final NamespacedKey MARKER = new NamespacedKey("pst", "marker");
    private static final NamespacedKey SESSION = new NamespacedKey("pocketshulker", "session");
    private static final NamespacedKey ESCROW_SESSION = new NamespacedKey("pocketshulker", "escrow_session");

    private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();
    /** Players whose client has said it finished loading; until then the server ignores item use. */
    private final Set<UUID> loaded = new HashSet<>();

    /** Every warning PocketShulker has logged since {@code pst warnings} last read them. */
    private final List<String> warnings = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void onEnable() {
        // Once every plugin is enabled. PocketShulker keeps its logger across a disable and enable.
        getServer().getScheduler().runTask(this, () -> {
            Plugin target = getServer().getPluginManager().getPlugin("PocketShulker");
            if (target == null) {
                return;
            }
            target.getLogger().addHandler(new Handler() {
                @Override
                public void publish(LogRecord record) {
                    if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                        PocketShulkerTestPlugin.this.warnings.add(record.getLevel() + " " + record.getMessage());
                    }
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            });
        });
        getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onLoaded(@NotNull PlayerClientLoadedWorldEvent event) {
                PocketShulkerTestPlugin.this.loaded.add(event.getPlayer().getUniqueId());
            }

            @EventHandler
            public void onQuit(@NotNull PlayerQuitEvent event) {
                PocketShulkerTestPlugin.this.loaded.remove(event.getPlayer().getUniqueId());
                PocketShulkerTestPlugin.this.attachments.remove(event.getPlayer().getUniqueId());
            }

            // Stand-ins for other plugins, switched on by "pst misbehave <what> <true|false>".

            @EventHandler(priority = EventPriority.HIGHEST)
            public void onOpen(@NotNull InventoryOpenEvent event) {
                if (PocketShulkerTestPlugin.this.misbehaving.contains("cancelopen")
                        && event.getInventory().getType() == InventoryType.SHULKER_BOX) {
                    event.setCancelled(true);
                }
            }

            /**
             * A plugin that cancels the death after PocketShulker has already handled it: both
             * listen at MONITOR, and PocketShulker is enabled first, so its handler runs first.
             */
            @EventHandler(priority = EventPriority.MONITOR)
            public void onDeathLate(@NotNull PlayerDeathEvent event) {
                if (PocketShulkerTestPlugin.this.misbehaving.contains("canceldeathlate")) {
                    event.setCancelled(true);
                }
            }

            /** A plugin that closes the window in the middle of a drag, before PocketShulker sees it. */
            @EventHandler(priority = EventPriority.LOWEST)
            public void onDragEarly(@NotNull InventoryDragEvent event) {
                if (PocketShulkerTestPlugin.this.misbehaving.contains("closeondrag")) {
                    event.getWhoClicked().closeInventory();
                }
            }

            /** The same, after PocketShulker has seen it. */
            @EventHandler(priority = EventPriority.MONITOR)
            public void onDragLate(@NotNull InventoryDragEvent event) {
                if (PocketShulkerTestPlugin.this.misbehaving.contains("closeondraglate")) {
                    event.getWhoClicked().closeInventory();
                }
            }

            @EventHandler(priority = EventPriority.HIGHEST)
            public void onDeath(@NotNull PlayerDeathEvent event) {
                if (PocketShulkerTestPlugin.this.misbehaving.contains("canceldeath")) {
                    event.setCancelled(true);
                }
                if (PocketShulkerTestPlugin.this.misbehaving.contains("cleardrops")) {
                    // What a graves plugin does: takes the drops for itself.
                    event.getDrops().clear();
                }
            }
        }, this);
    }

    private final Set<String> misbehaving = new HashSet<>();

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label,
                             @NotNull String @NotNull [] args) {
        if (args.length == 0) {
            sender.sendMessage("usage: pst give|givebox|count|box|escrow|openchest|perm|disable|enable|halt");
            return true;
        }
        sender.sendMessage(switch (args[0]) {
            case "give" -> give(player(args[1]), Material.matchMaterial(args[2]), Integer.parseInt(args[3]), args[4]);
            case "givebox" -> giveBox(player(args[1]), args[2], Integer.parseInt(args[3]), args.length > 4 ? args[4] : null);
            case "count" -> "count=" + count(args[1]);
            case "warnings" -> {
                // Read and forget: each test sees only what was logged since it last asked.
                synchronized (this.warnings) {
                    String logged = "warnings=" + this.warnings.size() + (this.warnings.isEmpty() ? "" : " " + String.join(" | ", this.warnings));
                    this.warnings.clear();
                    yield logged;
                }
            }
            case "box" -> box(player(args[1]), Integer.parseInt(args[2]));
            case "escrow" -> "escrow=" + hasEscrow(player(args[1]));
            case "ready" -> "loaded=" + this.loaded.contains(player(args[1]).getUniqueId());
            case "groundboxes" -> groundBoxes();
            case "givebooks" -> giveBooks(player(args[1]), args[2]);
            case "misbehave" -> {
                if (Boolean.parseBoolean(args[2])) {
                    this.misbehaving.add(args[1]);
                } else {
                    this.misbehaving.remove(args[1]);
                }
                yield "ok";
            }
            case "item" -> item(player(args[1]), Integer.parseInt(args[2]));
            case "plantescrow" -> plantEscrow(player(args[1]), args[2], Integer.parseInt(args[3]));
            case "corruptescrow" -> corruptEscrow(player(args[1]), args[2]);
            case "staletag" -> staleTag(player(args[1]), Integer.parseInt(args[2]));
            case "stackable" -> {
                // What a plugin that lets empty shulker boxes stack does to one.
                ItemStack item = player(args[1]).getInventory().getItem(Integer.parseInt(args[2]));
                if (item == null) {
                    yield "empty slot";
                }
                item.setData(DataComponentTypes.MAX_STACK_SIZE, 64);
                yield "ok";
            }
            case "copyitem" -> {
                // An exact copy of the item in the slot, added as any plugin adds an item.
                Player target = player(args[1]);
                ItemStack item = target.getInventory().getItem(Integer.parseInt(args[2]));
                yield item == null || !target.getInventory().addItem(item.clone()).isEmpty() ? "not added" : "ok";
            }
            case "invsee" -> {
                // What OpenInv or InvSee++ do: show an admin another player's own inventory.
                yield player(args[1]).openInventory(player(args[2]).getInventory()) == null ? "refused" : "opened";
            }
            case "openview" -> {
                // What an admin inventory viewer might do: show one player's open window to another.
                Inventory top = player(args[2]).getOpenInventory().getTopInventory();
                yield player(args[1]).openInventory(top) == null ? "refused" : "opened";
            }
            case "openchest" -> {
                player(args[1]).openInventory(Bukkit.createInventory(null, 27, Component.text("pst chest")));
                yield "ok";
            }
            case "perm" -> perm(player(args[1]), args[2], Boolean.parseBoolean(args[3]));
            case "disable" -> {
                getServer().getPluginManager().disablePlugin(pocketShulker());
                yield "ok";
            }
            case "enable" -> {
                getServer().getPluginManager().enablePlugin(pocketShulker());
                yield "ok";
            }
            case "pearl" -> {
                // An ender pearl of the player's own, thrown straight up: it lands back beside them
                // and teleports them, as a pearl thrown before opening the box would.
                player(args[1]).launchProjectile(EnderPearl.class, new Vector(0, 0.4, 0));
                yield "ok";
            }
            case "halt" -> {
                // A crash: no save, no shutdown hooks, no plugin disable.
                Runtime.getRuntime().halt(1);
                yield "unreachable";
            }
            default -> "unknown: " + args[0];
        });
        return true;
    }

    private static @NotNull Player player(@NotNull String name) {
        Player player = Bukkit.getPlayerExact(name);
        if (player == null) {
            throw new IllegalArgumentException("no online player " + name);
        }
        return player;
    }

    private @NotNull Plugin pocketShulker() {
        Plugin plugin = getServer().getPluginManager().getPlugin("PocketShulker");
        if (plugin == null) {
            throw new IllegalStateException("PocketShulker is not installed");
        }
        return plugin;
    }

    private static @NotNull ItemStack marked(@NotNull Material material, int amount, @NotNull String marker) {
        ItemStack item = new ItemStack(material, amount);
        item.editPersistentDataContainer(pdc -> pdc.set(MARKER, PersistentDataType.STRING, marker));
        return item;
    }

    private static @NotNull String give(@NotNull Player player, @Nullable Material material, int amount,
                                        @NotNull String marker) {
        if (material == null) {
            return "unknown material";
        }
        List<ItemStack> stacks = new ArrayList<>();
        for (int left = amount; left > 0; left -= material.getMaxStackSize()) {
            stacks.add(marked(material, Math.min(left, material.getMaxStackSize()), marker));
        }
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(stacks.toArray(ItemStack[]::new));
        return leftover.isEmpty() ? "ok" : "inventory full";
    }

    private static @NotNull String giveBox(@NotNull Player player, @NotNull String marker, int stacks,
                                           @Nullable String name) {
        List<ItemStack> contents = new ArrayList<>();
        for (int i = 0; i < stacks; i++) {
            contents.add(marked(Material.DIAMOND, 64, marker));
        }
        ItemStack box = new ItemStack(Material.SHULKER_BOX);
        if (!contents.isEmpty()) {
            box.setData(DataComponentTypes.CONTAINER, ItemContainerContents.containerContents(contents));
        }
        if (name != null) {
            box.setData(DataComponentTypes.CUSTOM_NAME, Component.text(name));
        }
        return player.getInventory().addItem(box).isEmpty() ? "ok" : "inventory full";
    }

    /**
     * A box of 27 marked writable books, each at vanilla's limit of 100 pages of 1024
     * characters: the largest ordinary contents a box can hold, for checking that escrowing it
     * in player data does not push the player file past what the server will save.
     */
    private static @NotNull String giveBooks(@NotNull Player player, @NotNull String marker) {
        List<String> pages = Collections.nCopies(100, "x".repeat(1024));
        List<ItemStack> books = new ArrayList<>();
        for (int i = 0; i < 27; i++) {
            ItemStack book = marked(Material.WRITABLE_BOOK, 1, marker);
            book.setData(DataComponentTypes.WRITABLE_BOOK_CONTENT,
                    WritableBookContent.writeableBookContent().addPages(pages).build());
            books.add(book);
        }
        ItemStack box = new ItemStack(Material.SHULKER_BOX);
        box.setData(DataComponentTypes.CONTAINER, ItemContainerContents.containerContents(books));
        return player.getInventory().addItem(box).isEmpty() ? "ok" : "inventory full";
    }

    private static @NotNull String box(@NotNull Player player, int slot) {
        ItemStack item = player.getInventory().getItem(slot);
        if (item == null || item.isEmpty()) {
            return "none";
        }
        return describe(item);
    }

    /**
     * The whole item in a slot, every component included, as the server would save it, as a
     * SHA-256 of its JSON with keys sorted at every level. Unlike {@code data get}, nothing is
     * cut short, and the answer fits in one RCON reply however big the item is. Components are
     * an unordered map, so sorting makes equal items hash equal, and only equal items.
     */
    @SuppressWarnings("deprecation")
    private static @NotNull String item(@NotNull Player player, int slot) {
        ItemStack item = player.getInventory().getItem(slot);
        if (item == null || item.isEmpty()) {
            return "item=none";
        }
        String json = canonical(Bukkit.getUnsafe().serializeItemAsJson(item));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8));
            return "item=sha256:" + HexFormat.of().formatHex(digest) + " length=" + json.length();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static @NotNull String canonical(@NotNull JsonElement element) {
        if (element.isJsonObject()) {
            List<String> entries = new ArrayList<>();
            new TreeMap<>(element.getAsJsonObject().asMap())
                    .forEach((key, value) -> entries.add(new JsonPrimitive(key) + ":" + canonical(value)));
            return "{" + String.join(",", entries) + "}";
        }
        if (element.isJsonArray()) {
            List<String> entries = new ArrayList<>();
            element.getAsJsonArray().forEach(value -> entries.add(canonical(value)));
            return "[" + String.join(",", entries) + "]";
        }
        return element.toString();
    }

    /** Every shulker box lying on the ground, described as {@code pst box} describes one. */
    private static @NotNull String groundBoxes() {
        List<String> boxes = new ArrayList<>();
        for (World world : Bukkit.getWorlds()) {
            for (Item entity : world.getEntitiesByClass(Item.class)) {
                if (Tag.SHULKER_BOXES.isTagged(entity.getItemStack().getType())) {
                    boxes.add("{" + describe(entity.getItemStack()) + "}");
                }
            }
        }
        return "boxes=" + boxes.size() + " " + String.join(" ", boxes);
    }

    /**
     * What a crash leaves behind: the box in slot 0 tagged and emptied, and its contents (here,
     * {@code stacks} stacks of marked diamonds) in the player's escrow, with no session open.
     * Written through PocketShulker's PDC keys by name, because that is the state to reproduce.
     */
    private static @NotNull String plantEscrow(@NotNull Player player, @NotNull String marker, int stacks) {
        ItemStack box = boxIn(player, 0);
        if (box == null) {
            return "no box in slot 0";
        }
        String session = UUID.randomUUID().toString();
        box.resetData(DataComponentTypes.CONTAINER);
        tag(player, 0, box, session);
        player.getPersistentDataContainer().set(ESCROW_SESSION, PersistentDataType.STRING, session);
        for (int i = 0; i < stacks; i++) {
            player.getPersistentDataContainer().set(escrowSlot(i),
                    PersistentDataType.BYTE_ARRAY, marked(Material.DIAMOND, 64, marker).serializeAsBytes());
        }
        return "ok";
    }

    /**
     * An escrow nothing can fully read: a session id that is not a UUID, slot 0 holding bytes
     * that are not an item, and slot 1 a stack of 64 marked diamonds. What another plugin, a data
     * editor, or a datapack removing an item can leave behind.
     */
    private static @NotNull String corruptEscrow(@NotNull Player player, @NotNull String marker) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        data.set(ESCROW_SESSION, PersistentDataType.STRING, "not-a-session");
        data.set(escrowSlot(0), PersistentDataType.BYTE_ARRAY, new byte[] {1, 2, 3});
        data.set(escrowSlot(1), PersistentDataType.BYTE_ARRAY, marked(Material.DIAMOND, 64, marker).serializeAsBytes());
        return "ok";
    }

    /**
     * Tags the box in the slot with a session that no longer exists, as a box that left the
     * inventory by an unlisted path while open keeps its tag until it is next opened.
     */
    private static @NotNull String staleTag(@NotNull Player player, int slot) {
        ItemStack box = boxIn(player, slot);
        if (box == null) {
            return "no box in slot " + slot;
        }
        tag(player, slot, box, UUID.randomUUID().toString());
        return "ok";
    }

    private static @Nullable ItemStack boxIn(@NotNull Player player, int slot) {
        ItemStack item = player.getInventory().getItem(slot);
        return item != null && Tag.SHULKER_BOXES.isTagged(item.getType()) ? item : null;
    }

    /** Tags the box with the session id, under PocketShulker's key, and puts it back in its slot. */
    private static void tag(@NotNull Player player, int slot, @NotNull ItemStack box, @NotNull String session) {
        box.editPersistentDataContainer(pdc -> pdc.set(SESSION, PersistentDataType.STRING, session));
        player.getInventory().setItem(slot, box);
    }

    /** Any of the escrow's keys, not only the session's: a cleared escrow leaves none behind. */
    private static boolean hasEscrow(@NotNull Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (data.has(ESCROW_SESSION)) {
            return true;
        }
        for (int slot = 0; slot < 27; slot++) {
            if (data.has(escrowSlot(slot))) {
                return true;
            }
        }
        return false;
    }

    private static @NotNull NamespacedKey escrowSlot(int slot) {
        return new NamespacedKey("pocketshulker", "escrow_slot_" + slot);
    }

    private static @NotNull String describe(@NotNull ItemStack item) {
        boolean tagged = item.getPersistentDataContainer().has(SESSION);
        List<String> entries = new ArrayList<>();
        ItemContainerContents container = item.getData(DataComponentTypes.CONTAINER);
        if (container != null) {
            List<ItemStack> contents = container.contents();
            for (int i = 0; i < contents.size(); i++) {
                ItemStack inside = contents.get(i);
                if (!inside.isEmpty()) {
                    entries.add(i + ":" + inside.getType() + ":" + inside.getAmount());
                }
            }
        }
        return "type=" + item.getType() + " count=" + item.getAmount() + " tagged=" + tagged
                + " contents=[" + String.join(",", entries) + "]";
    }

    private @NotNull String perm(@NotNull Player player, @NotNull String node, boolean value) {
        this.attachments.computeIfAbsent(player.getUniqueId(), id -> player.addAttachment(this)).setPermission(node, value);
        return "ok";
    }

    /** Every marked item on the server: players, entities, and block inventories in loaded chunks. */
    private static long count(@NotNull String marker) {
        Set<Inventory> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        long total = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            total += count(seen, player.getInventory(), marker);
            total += count(player.getItemOnCursor(), marker);
            total += count(seen, player.getEnderChest(), marker);
            // The open top inventory: a PocketShulker view, a chest, or the player's crafting grid.
            total += count(seen, player.getOpenInventory().getTopInventory(), marker);
        }
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                total += countEntity(seen, entity, marker);
            }
            for (Chunk chunk : world.getLoadedChunks()) {
                for (BlockState state : chunk.getTileEntities()) {
                    if (state instanceof BlockInventoryHolder holder) {
                        total += count(seen, holder.getInventory(), marker);
                    }
                }
            }
        }
        return total;
    }

    private static long countEntity(@NotNull Set<Inventory> seen, @NotNull Entity entity, @NotNull String marker) {
        if (entity instanceof Player) {
            return 0;
        }
        long total = 0;
        if (entity instanceof Item item) {
            total += count(item.getItemStack(), marker);
        }
        if (entity instanceof ItemFrame frame) {
            total += count(frame.getItem(), marker);
        }
        if (entity instanceof LivingEntity living) {
            EntityEquipment equipment = living.getEquipment();
            if (equipment != null) {
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    if (living.canUseEquipmentSlot(slot)) {
                        total += count(equipment.getItem(slot), marker);
                    }
                }
            }
        }
        if (entity instanceof InventoryHolder holder) {
            total += count(seen, holder.getInventory(), marker);
        }
        return total;
    }

    private static long count(@NotNull Set<Inventory> seen, @NotNull Inventory inventory, @NotNull String marker) {
        if (!seen.add(inventory)) {
            return 0;
        }
        long total = 0;
        for (ItemStack item : inventory.getContents()) {
            total += count(item, marker);
        }
        return total;
    }

    /** The marked amount of this stack, plus whatever is inside it, at any depth. */
    private static long count(@Nullable ItemStack item, @NotNull String marker) {
        if (item == null || item.isEmpty()) {
            return 0;
        }
        long total = marker.equals(item.getPersistentDataContainer().get(MARKER, PersistentDataType.STRING))
                ? item.getAmount() : 0;
        ItemContainerContents container = item.getData(DataComponentTypes.CONTAINER);
        if (container != null) {
            for (ItemStack inside : container.contents()) {
                total += count(inside, marker) * item.getAmount();
            }
        }
        BundleContents bundle = item.getData(DataComponentTypes.BUNDLE_CONTENTS);
        if (bundle != null) {
            for (ItemStack inside : bundle.contents()) {
                total += count(inside, marker) * item.getAmount();
            }
        }
        return total;
    }
}
