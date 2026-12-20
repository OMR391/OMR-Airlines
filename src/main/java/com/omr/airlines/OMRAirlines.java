package com.omr.airlines;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class OMRAirlines extends JavaPlugin implements Listener {
    private final Map<UUID, Selection> selections = new HashMap<>();
    private NamespacedKey keyId;

    @Override
    public void onEnable() {
        keyId = new NamespacedKey(this, "aircraft_id");
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("OMR Airlines foundation enabled.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command must be used in-game.");
            return true;
        }
        if (!player.hasPermission("omrairlines.manage")) {
            player.sendMessage(Component.text("You don't have permission."));
            return true;
        }
        if (args.length == 0) {
            player.sendMessage(Component.text("OMR Airlines: /aircraft wand | create <id> | key <id> | list | info <id>"));
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "wand" -> {
                ItemStack wand = new ItemStack(Material.STICK);
                ItemMeta meta = wand.getItemMeta();
                meta.displayName(Component.text("OMR Aircraft Selector"));
                wand.setItemMeta(meta);
                player.getInventory().addItem(wand);
                player.sendMessage(Component.text("Selector given. Left-click a block for point 1; right-click for point 2."));
            }
            case "create" -> {
                if (args.length < 2) {
                    player.sendMessage(Component.text("Usage: /aircraft create <id>"));
                    return true;
                }
                String id = cleanId(args[1]);
                if (id == null) {
                    player.sendMessage(Component.text("ID must contain only letters, numbers, _ or - (max 24 chars)."));
                    return true;
                }
                if (getConfig().contains("aircraft." + id)) {
                    player.sendMessage(Component.text("That aircraft ID already exists."));
                    return true;
                }
                Selection selection = selections.get(player.getUniqueId());
                if (selection == null || selection.pos1 == null || selection.pos2 == null) {
                    player.sendMessage(Component.text("Select both corners first using /aircraft wand."));
                    return true;
                }
                if (!selection.pos1.getWorld().equals(selection.pos2.getWorld())) {
                    player.sendMessage(Component.text("Both corners must be in the same world."));
                    return true;
                }
                String path = "aircraft." + id;
                getConfig().set(path + ".world", selection.pos1.getWorld().getName());
                getConfig().set(path + ".x1", Math.min(selection.pos1.getBlockX(), selection.pos2.getBlockX()));
                getConfig().set(path + ".y1", Math.min(selection.pos1.getBlockY(), selection.pos2.getBlockY()));
                getConfig().set(path + ".z1", Math.min(selection.pos1.getBlockZ(), selection.pos2.getBlockZ()));
                getConfig().set(path + ".x2", Math.max(selection.pos1.getBlockX(), selection.pos2.getBlockX()));
                getConfig().set(path + ".y2", Math.max(selection.pos1.getBlockY(), selection.pos2.getBlockY()));
                getConfig().set(path + ".z2", Math.max(selection.pos1.getBlockZ(), selection.pos2.getBlockZ()));
                getConfig().set(path + ".owner", player.getUniqueId().toString());
                saveConfig();
                player.sendMessage(Component.text("Aircraft '" + id + "' registered. Its blocks have NOT been moved or changed."));
            }
            case "key" -> {
                if (args.length < 2) {
                    player.sendMessage(Component.text("Usage: /aircraft key <id>"));
                    return true;
                }
                String id = cleanId(args[1]);
                if (id == null || !getConfig().contains("aircraft." + id)) {
                    player.sendMessage(Component.text("Unknown aircraft ID."));
                    return true;
                }
                String owner = getConfig().getString("aircraft." + id + ".owner", "");
                if (!player.isOp() && !player.getUniqueId().toString().equals(owner)) {
                    player.sendMessage(Component.text("Only the aircraft owner or an operator can issue its key."));
                    return true;
                }
                ItemStack key = new ItemStack(Material.TRIPWIRE_HOOK);
                ItemMeta meta = key.getItemMeta();
                meta.displayName(Component.text("OMR Aircraft Key: " + id));
                meta.getPersistentDataContainer().set(keyId, PersistentDataType.STRING, id);
                key.setItemMeta(meta);
                Map<Integer, ItemStack> leftovers = player.getInventory().addItem(key);
                leftovers.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
                player.sendMessage(Component.text("Key created for aircraft '" + id + "'. Keep it safe."));
            }
            case "list" -> {
                var section = getConfig().getConfigurationSection("aircraft");
                if (section == null || section.getKeys(false).isEmpty()) {
                    player.sendMessage(Component.text("No aircraft registered yet."));
                } else {
                    player.sendMessage(Component.text("Registered aircraft: " + String.join(", ", section.getKeys(false))));
                }
            }
            case "info" -> {
                if (args.length < 2 || !getConfig().contains("aircraft." + args[1])) {
                    player.sendMessage(Component.text("Usage: /aircraft info <id>"));
                    return true;
                }
                String p = "aircraft." + args[1];
                player.sendMessage(Component.text("Aircraft " + args[1] + " | World: " +
                        getConfig().getString(p + ".world") + " | Owner: " + getConfig().getString(p + ".owner")));
                player.sendMessage(Component.text("Registered bounds: (" +
                        getConfig().getInt(p + ".x1") + ", " + getConfig().getInt(p + ".y1") + ", " + getConfig().getInt(p + ".z1") +
                        ") to (" + getConfig().getInt(p + ".x2") + ", " + getConfig().getInt(p + ".y2") + ", " +
                        getConfig().getInt(p + ".z2") + ")."));
            }
            default -> player.sendMessage(Component.text("Use /aircraft wand | create <id> | key <id> | list | info <id>"));
        }
        return true;
    }

    @EventHandler
    public void onSelect(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null) return;
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.STICK) return;
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasDisplayName() ||
                !meta.displayName().equals(Component.text("OMR Aircraft Selector"))) return;

        Player player = event.getPlayer();
        Selection selection = selections.computeIfAbsent(player.getUniqueId(), ignored -> new Selection());
        if (event.getAction() == Action.LEFT_CLICK_BLOCK) {
            selection.pos1 = event.getClickedBlock().getLocation();
            player.sendMessage(Component.text("Point 1 set: " + coords(event.getClickedBlock())));
            event.setCancelled(true);
        } else if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            selection.pos2 = event.getClickedBlock().getLocation();
            player.sendMessage(Component.text("Point 2 set: " + coords(event.getClickedBlock())));
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onAircraftKeyUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK && event.getAction() != Action.RIGHT_CLICK_AIR) return;
        ItemStack item = event.getItem();
        if (item == null || !item.hasItemMeta()) return;
        String id = item.getItemMeta().getPersistentDataContainer().get(keyId, PersistentDataType.STRING);
        if (id == null || !getConfig().contains("aircraft." + id)) return;

        Player player = event.getPlayer();
        if (event.getClickedBlock() != null && isInside(id, event.getClickedBlock().getLocation())) {
            event.setCancelled(true);
            player.sendMessage(Component.text("Key accepted for '" + id + "'. Flight controls are not included in this foundation build yet."));
        }
    }

    private boolean isInside(String id, Location location) {
        String p = "aircraft." + id;
        World world = Bukkit.getWorld(getConfig().getString(p + ".world", ""));
        if (world == null || !world.equals(location.getWorld())) return false;
        int x = location.getBlockX(), y = location.getBlockY(), z = location.getBlockZ();
        return x >= getConfig().getInt(p + ".x1") && x <= getConfig().getInt(p + ".x2")
                && y >= getConfig().getInt(p + ".y1") && y <= getConfig().getInt(p + ".y2")
                && z >= getConfig().getInt(p + ".z1") && z <= getConfig().getInt(p + ".z2");
    }

    private String cleanId(String input) {
        if (input.length() > 24 || !input.matches("[A-Za-z0-9_-]+")) return null;
        return input.toLowerCase();
    }

    private String coords(Block block) {
        return block.getX() + ", " + block.getY() + ", " + block.getZ();
    }

    private static final class Selection {
        private Location pos1;
        private Location pos2;
    }
}
