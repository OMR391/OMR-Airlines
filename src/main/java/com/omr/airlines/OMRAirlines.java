package com.omr.airlines;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class OMRAirlines extends JavaPlugin implements Listener {
    private static final List<String> ADMIN = List.of("wand", "create", "delete", "key", "rekey", "pilot",
            "setseat", "front", "airport", "route");
    private static final List<String> USER = List.of("info", "list", "seat", "takeoff", "land", "fly", "restore");

    private final Map<UUID, Location[]> selections = new HashMap<>();
    private final Map<String, Aircraft> fleet = new HashMap<>();
    private final Map<String, Flight> flights = new HashMap<>();
    private NamespacedKey keyId, keySerial, wandKey, returnKey;
    private File folder;
    private BukkitTask task;

    @Override
    public void onEnable() {
        keyId = new NamespacedKey(this, "aircraft_id");
        keySerial = new NamespacedKey(this, "key_serial");
        wandKey = new NamespacedKey(this, "wand");
        returnKey = new NamespacedKey(this, "return_location");
        saveDefaultConfig();
        folder = new File(getDataFolder(), "aircraft");
        folder.mkdirs();
        loadFleet();
        migrateOldRegistrations();
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("OMR Airlines enabled: " + fleet.size() + " aircraft.");
    }

    @Override
    public void onDisable() {
        for (Flight f : List.copyOf(flights.values())) stop(f.aircraft);
        if (task != null) task.cancel();
    }

    private void loadFleet() {
        File[] files = folder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files == null) return;
        for (File file : files) {
            Aircraft a = new Aircraft(folder, file.getName().replace(".yml", ""));
            try {
                a.load();
                fleet.put(a.id, a);
                // Recover after a crash: put missing home blocks back.
                if (a.removed) a.restore();
            } catch (RuntimeException e) {
                getLogger().severe("Could not load " + file.getName() + ": " + e.getMessage());
            }
        }
    }

    /** Copies v0.1.0 registrations from config.yml. The old entries are left untouched. */
    private void migrateOldRegistrations() {
        ConfigurationSection old = getConfig().getConfigurationSection("aircraft");
        if (old == null) return;
        for (String id : old.getKeys(false)) {
            if (fleet.containsKey(id) || new File(folder, id + ".yml").exists()) continue;
            ConfigurationSection s = old.getConfigurationSection(id);
            World w = s == null ? null : Bukkit.getWorld(s.getString("world", ""));
            if (w == null) {
                getLogger().warning("Old aircraft '" + id + "' not imported: world not loaded.");
                continue;
            }
            Aircraft a = new Aircraft(folder, id);
            String error = a.capture(w, s.getInt("x1"), s.getInt("y1"), s.getInt("z1"),
                    s.getInt("x2"), s.getInt("y2"), s.getInt("z2"), maxBlocks());
            if (error != null) {
                getLogger().warning("Old aircraft '" + id + "' not imported: " + error);
                continue;
            }
            try {
                a.owner = UUID.fromString(s.getString("owner", ""));
            } catch (IllegalArgumentException ignored) {
                // no owner recorded
            }
            if (a.save()) fleet.put(id, a);
        }
    }

    private int maxBlocks() {
        return getConfig().getInt("limits.max-blocks", 1500);
    }

    private static void say(CommandSender to, String text) {
        to.sendMessage(Component.text(text));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            say(sender, "This command must be used in-game.");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase();
        if (!ADMIN.contains(sub) && !USER.contains(sub)) {
            say(player, "/aircraft " + String.join(" | ", USER) + " | " + String.join(" | ", ADMIN));
            return true;
        }
        if (!player.hasPermission(ADMIN.contains(sub) ? "omrairlines.manage" : "omrairlines.use")) {
            say(player, "You don't have permission.");
            return true;
        }
        switch (sub) {
            case "wand" -> giveWand(player);
            case "list" -> say(player, fleet.isEmpty() ? "No aircraft registered yet."
                    : "Aircraft: " + String.join(", ", fleet.keySet()));
            case "create" -> create(player, args);
            case "airport" -> airport(player, args);
            case "route" -> route(player, args);
            case "fly" -> {
                if (args.length < 3) say(player, "Usage: /aircraft fly <route> <id>");
                else fly(player, args[1].toLowerCase(), args[2].toLowerCase());
            }
            case "pilot" -> {
                Aircraft a = args.length < 3 ? null : fleet.get(args[2].toLowerCase());
                OfflinePlayer target = a == null ? null : Bukkit.getOfflinePlayerIfCached(args[1]);
                if (target == null) say(player, "Usage: /aircraft pilot <known player> <id>");
                else {
                    a.pilots.add(target.getUniqueId());
                    a.save();
                    say(player, args[1] + " can now fly " + a.id + ". Give them a key too.");
                }
            }
            default -> {
                Aircraft a = args.length < 2 ? null : fleet.get(args[1].toLowerCase());
                if (a == null) say(player, "Unknown aircraft. Usage: /aircraft " + sub + " <id>");
                else aircraftCommand(player, sub, a, args);
            }
        }
        return true;
    }

    private void aircraftCommand(Player player, String sub, Aircraft a, String[] args) {
        Flight f = flights.get(a.id);
        boolean confirmed = args.length > 2 && args[2].equalsIgnoreCase("confirm");
        switch (sub) {
            case "info" -> say(player, a.id + " | world " + a.world + " | blocks " + a.parts.size()
                    + " | passenger seats " + a.seats.size() + " | pilot seat " + (a.pilotSeat != null)
                    + " | " + (f != null ? "active" : "parked"));
            case "key" -> giveKey(player, a);
            case "rekey" -> {
                a.keySerial++;
                a.save();
                say(player, "All old keys for " + a.id + " are now invalid.");
            }
            case "front" -> {
                if (f != null) say(player, "Restore the aircraft first.");
                else {
                    a.yaw = cardinal(player);
                    a.save();
                    say(player, "Nose direction set to the way you are facing.");
                }
            }
            case "setseat" -> {
                String type = args.length > 2 ? args[2].toLowerCase() : "";
                if (f != null) say(player, "Restore the aircraft first.");
                else if (!a.contains(player.getLocation())) say(player, "Stand inside the aircraft, on the seat spot.");
                else if (!type.equals("pilot") && !type.equals("passenger")) say(player, "Usage: /aircraft setseat <id> pilot|passenger");
                else {
                    Vector v = player.getLocation().toVector().subtract(a.homeOrigin());
                    if (type.equals("pilot")) a.pilotSeat = v;
                    else if (a.seats.size() < getConfig().getInt("passengers.max", 8)) a.seats.add(v);
                    else {
                        say(player, "Passenger limit reached.");
                        return;
                    }
                    a.save();
                    say(player, type + " seat saved.");
                }
            }
            case "delete" -> {
                if (!confirmed) say(player, "Type /aircraft delete " + a.id + " confirm");
                else if (!stop(a)) say(player, "Cannot restore all blocks. Clear the parking spot first.");
                else {
                    a.deleteFile();
                    fleet.remove(a.id);
                    getConfig().set("aircraft." + a.id, null);
                    saveConfig();
                    say(player, "Registration deleted. The blocks stay at the airport.");
                }
            }
            case "takeoff" -> takeoff(player, a, confirmed);
            case "seat" -> {
                if (f == null) say(player, "The pilot must start it first: /aircraft takeoff " + a.id + " confirm");
                else board(player, f);
            }
            case "land" -> {
                if (!authorized(player, a)) say(player, "You need authorization and this aircraft's key.");
                else if (f == null) say(player, "It is already parked.");
                else {
                    f.land();
                    say(player, "Landing.");
                }
            }
            case "restore" -> {
                if (!authorized(player, a)) say(player, "You need authorization and this aircraft's key.");
                else say(player, stop(a) ? "Aircraft restored at its airport."
                        : "Some blocks were not restored: the space is occupied. Clear it and retry.");
            }
            default -> say(player, "Unknown command.");
        }
    }

    private void create(Player player, String[] args) {
        String id = args.length < 2 ? "" : args[1].toLowerCase();
        Location[] s = selections.get(player.getUniqueId());
        if (!id.matches("[a-z0-9_-]{1,24}")) say(player, "Usage: /aircraft create <id> (letters, numbers, _ -)");
        else if (fleet.containsKey(id) || getConfig().contains("aircraft." + id)) say(player, "That ID already exists.");
        else if (s == null || s[0] == null || s[1] == null || !s[0].getWorld().equals(s[1].getWorld())) {
            say(player, "Select two corners in the same world with /aircraft wand.");
        } else {
            int x1 = Math.min(s[0].getBlockX(), s[1].getBlockX()), x2 = Math.max(s[0].getBlockX(), s[1].getBlockX());
            int y1 = Math.min(s[0].getBlockY(), s[1].getBlockY()), y2 = Math.max(s[0].getBlockY(), s[1].getBlockY());
            int z1 = Math.min(s[0].getBlockZ(), s[1].getBlockZ()), z2 = Math.max(s[0].getBlockZ(), s[1].getBlockZ());
            for (Aircraft o : fleet.values()) {
                if (o.world.equals(s[0].getWorld().getName())
                        && x1 < o.minX + o.sizeX && x2 >= o.minX && y1 < o.minY + o.sizeY && y2 >= o.minY
                        && z1 < o.minZ + o.sizeZ && z2 >= o.minZ) {
                    say(player, "Selection overlaps aircraft " + o.id + ".");
                    return;
                }
            }
            Aircraft a = new Aircraft(folder, id);
            String error = a.capture(s[0].getWorld(), x1, y1, z1, x2, y2, z2, maxBlocks());
            a.owner = player.getUniqueId();
            a.yaw = cardinal(player);
            if (error != null) say(player, error);
            else if (!a.save()) say(player, "Save failed, see console.");
            else {
                fleet.put(id, a);
                say(player, "Registered " + id + " (" + a.parts.size() + " blocks). Nose = the way you face now.");
                say(player, "Next: /aircraft setseat " + id + " pilot");
            }
        }
    }

    private static float cardinal(Player p) {
        return Math.round(p.getLocation().getYaw() / 90f) * 90f;
    }

    private void takeoff(Player player, Aircraft a, boolean confirmed) {
        if (!authorized(player, a)) {
            say(player, "You need authorization and this aircraft's key.");
            return;
        }
        Flight f = flights.get(a.id);
        if (f != null) {
            board(player, f, true);
            return;
        }
        if (a.pilotSeat == null) {
            say(player, "Set a pilot seat first: /aircraft setseat " + a.id + " pilot");
            return;
        }
        World w = Bukkit.getWorld(a.world);
        if (!confirmed) {
            say(player, "This lifts the blocks off the airport (restore brings them back). Type /aircraft takeoff "
                    + a.id + " confirm");
            return;
        }
        if (w == null || !player.getWorld().equals(w)
                || player.getLocation().toVector().distance(a.homeOrigin()) > a.sizeX + a.sizeZ + 10) {
            say(player, "Go to the aircraft first.");
            return;
        }
        String error = a.removeFromWorld();
        if (error != null) {
            say(player, error);
            return;
        }
        f = new Flight(this, a, w);
        flights.put(a.id, f);
        f.spawn();
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(this, () -> flights.values().forEach(Flight::tick), 1, 1);
        }
        board(player, f, true);
        say(player, "Engines on. W/S speed, A/D turn, Space up (after speed " 
                + getConfig().getDouble("flight.takeoff-speed", 6) + "), Shift down. Shift when stopped on ground = exit.");
    }

    private boolean stop(Aircraft a) {
        Flight f = flights.remove(a.id);
        if (f != null) f.close(returnKey);
        if (flights.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
        return !a.removed || a.restore() == 0;
    }

    private void board(Player player, Flight f) {
        board(player, f, false);
    }

    private void board(Player player, Flight f, boolean asPilot) {
        if (flightOf(player) != null) {
            say(player, "You are already seated.");
            return;
        }
        Location here = player.getLocation();
        if (!here.getWorld().equals(f.location().getWorld())
                || here.distance(f.location()) > f.aircraft.sizeX + f.aircraft.sizeZ + 10) {
            say(player, "Go closer to the aircraft.");
            return;
        }
        for (int i = asPilot ? 0 : 1; i < (asPilot ? 1 : f.seats.size()); i++) {
            ArmorStand seat = f.seats.get(i);
            if (!seat.getPassengers().isEmpty()) continue;
            player.getPersistentDataContainer().set(returnKey, PersistentDataType.STRING,
                    here.getWorld().getName() + ";" + here.getX() + ";" + here.getY() + ";" + here.getZ());
            seat.addPassenger(player);
            return;
        }
        say(player, "No free seat.");
    }

    private Flight flightOf(Player p) {
        for (Flight f : flights.values()) {
            if (p.getVehicle() != null && f.seats.contains(p.getVehicle())) return f;
        }
        return null;
    }

    /** Removes a rider safely: beside a parked aircraft, otherwise back where they boarded. */
    void eject(Flight f, Player p) {
        boolean closing = f.closing;
        f.closing = true;
        p.leaveVehicle();
        f.closing = closing;
        if (f.isStationary() && !closing) {
            p.getPersistentDataContainer().remove(returnKey);
        } else {
            goBack(p);
        }
        p.setFallDistance(0);
    }

    private void goBack(Player p) {
        String value = p.getPersistentDataContainer().get(returnKey, PersistentDataType.STRING);
        if (value == null) return;
        p.getPersistentDataContainer().remove(returnKey);
        String[] s = value.split(";");
        World w = Bukkit.getWorld(s[0]);
        if (w != null) {
            p.teleport(new Location(w, Double.parseDouble(s[1]), Double.parseDouble(s[2]), Double.parseDouble(s[3])));
        }
        p.setFallDistance(0);
    }

    boolean ticketInUse(Flight except, World world, long key) {
        for (Flight f : flights.values()) if (f != except && f.holdsTicket(world, key)) return true;
        return false;
    }

    @EventHandler
    public void onDismount(EntityDismountEvent event) {
        if (!(event.getEntity() instanceof Player p)) return;
        for (Flight f : flights.values()) {
            if (!f.seats.contains(event.getDismounted()) || f.closing || p.isDead()) continue;
            if (!f.isStationary()) event.setCancelled(true);
            else p.getPersistentDataContainer().remove(returnKey);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Flight f = flightOf(event.getPlayer());
        if (f != null) eject(f, event.getPlayer());
        selections.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Flight f = flightOf(event.getEntity());
        if (f == null) return;
        f.closing = true;
        event.getEntity().leaveVehicle();
        f.closing = false;
        event.getEntity().getPersistentDataContainer().remove(returnKey);
    }

    /** Only has an effect if the server stopped without ejecting this player. */
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        goBack(event.getPlayer());
    }

    private boolean authorized(Player p, Aircraft a) {
        if (p.hasPermission("omrairlines.manage")) return true;
        if (!p.getUniqueId().equals(a.owner) && !a.pilots.contains(p.getUniqueId())) return false;
        for (ItemStack item : p.getInventory().getContents()) {
            if (item == null || !item.hasItemMeta()) continue;
            var data = item.getItemMeta().getPersistentDataContainer();
            if (a.id.equals(data.get(keyId, PersistentDataType.STRING))
                    && data.getOrDefault(keySerial, PersistentDataType.INTEGER, 1) == a.keySerial) {
                return true;
            }
        }
        return false;
    }

    private void giveKey(Player player, Aircraft a) {
        ItemStack key = new ItemStack(Material.TRIPWIRE_HOOK);
        ItemMeta meta = key.getItemMeta();
        meta.displayName(Component.text("OMR Aircraft Key: " + a.id));
        meta.getPersistentDataContainer().set(keyId, PersistentDataType.STRING, a.id);
        meta.getPersistentDataContainer().set(keySerial, PersistentDataType.INTEGER, a.keySerial);
        key.setItemMeta(meta);
        player.getInventory().addItem(key).values()
                .forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
        say(player, "Key created for " + a.id + ".");
    }

    private void giveWand(Player player) {
        ItemStack wand = new ItemStack(Material.STICK);
        ItemMeta meta = wand.getItemMeta();
        meta.displayName(Component.text("OMR Aircraft Selector"));
        meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BOOLEAN, true);
        wand.setItemMeta(meta);
        player.getInventory().addItem(wand);
        say(player, "Left-click corner 1, right-click corner 2.");
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        ItemStack item = event.getItem();
        if (item == null || !item.hasItemMeta()) return;
        var data = item.getItemMeta().getPersistentDataContainer();
        Player player = event.getPlayer();
        Block block = event.getClickedBlock();

        if (data.has(wandKey) && block != null && player.hasPermission("omrairlines.manage")) {
            Location[] s = selections.computeIfAbsent(player.getUniqueId(), u -> new Location[2]);
            int i = event.getAction() == Action.LEFT_CLICK_BLOCK ? 0 : event.getAction() == Action.RIGHT_CLICK_BLOCK ? 1 : -1;
            if (i < 0) return;
            s[i] = block.getLocation();
            event.setCancelled(true);
            say(player, "Point " + (i + 1) + ": " + block.getX() + " " + block.getY() + " " + block.getZ());
            return;
        }
        String id = data.get(keyId, PersistentDataType.STRING);
        Aircraft a = id == null ? null : fleet.get(id);
        if (a != null && block != null && event.getAction() == Action.RIGHT_CLICK_BLOCK && a.contains(block.getLocation())) {
            event.setCancelled(true);
            takeoff(player, a, false);
        }
    }

    private void airport(Player player, String[] args) {
        if (args.length < 3 || !args[1].equalsIgnoreCase("create") || !args[2].matches("[A-Za-z0-9_-]{1,24}")) {
            say(player, "Usage: /aircraft airport create <name> (stand where the plane's centre should land)");
            return;
        }
        Location l = player.getLocation();
        l.setYaw(cardinal(player));
        getConfig().set("airports." + args[2].toLowerCase(), l);
        saveConfig();
        say(player, "Airport saved.");
    }

    private void route(Player player, String[] args) {
        if (args.length < 5 || !args[1].equalsIgnoreCase("create") || !args[2].matches("[A-Za-z0-9_-]{1,24}")) {
            say(player, "Usage: /aircraft route create <name> <from> <to>");
            return;
        }
        Location from = getConfig().getLocation("airports." + args[3].toLowerCase());
        Location to = getConfig().getLocation("airports." + args[4].toLowerCase());
        if (from == null || to == null || !from.getWorld().equals(to.getWorld())) {
            say(player, "Both airports must exist in the same world.");
            return;
        }
        String path = "routes." + args[2].toLowerCase();
        getConfig().set(path + ".from", args[3].toLowerCase());
        getConfig().set(path + ".to", args[4].toLowerCase());
        saveConfig();
        say(player, "Route saved. Start the aircraft, then /aircraft fly " + args[2] + " <id>");
    }

    private void fly(Player player, String name, String id) {
        Aircraft a = fleet.get(id);
        Flight f = flights.get(id);
        Location from = getConfig().getLocation("airports." + getConfig().getString("routes." + name + ".from"));
        Location to = getConfig().getLocation("airports." + getConfig().getString("routes." + name + ".to"));
        if (a == null || !authorized(player, a)) say(player, "Unknown aircraft, or you are not authorized.");
        else if (f == null) say(player, "Start it first: /aircraft takeoff " + id + " confirm");
        else if (from == null || to == null) say(player, "Unknown route.");
        else if (!f.location().getWorld().equals(from.getWorld()) || f.location().distance(from) > 30) {
            say(player, "The aircraft is not at the departure airport.");
        } else {
            f.fly(to);
            say(player, "Autopilot on. Any flight key returns to manual.");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        List<String> options = new ArrayList<>();
        String sub = args[0].toLowerCase();
        if (args.length == 1) {
            options.addAll(USER);
            if (sender.hasPermission("omrairlines.manage")) options.addAll(ADMIN);
        } else if (sub.equals("airport") || sub.equals("route")) {
            if (args.length == 2) options.add("create");
            else if (sub.equals("route") && args.length > 3) options.addAll(keys("airports"));
        } else if (sub.equals("fly")) {
            options.addAll(args.length == 2 ? keys("routes") : fleet.keySet());
        } else if (sub.equals("pilot")) {
            if (args.length == 2) Bukkit.getOnlinePlayers().forEach(p -> options.add(p.getName()));
            else options.addAll(fleet.keySet());
        } else if (args.length == 2) {
            options.addAll(fleet.keySet());
        } else if (sub.equals("setseat")) {
            options.addAll(List.of("pilot", "passenger"));
        } else if (sub.equals("takeoff") || sub.equals("delete")) {
            options.add("confirm");
        }
        String typed = args[args.length - 1].toLowerCase();
        return options.stream().filter(o -> o.toLowerCase().startsWith(typed)).sorted().toList();
    }

    private List<String> keys(String path) {
        ConfigurationSection s = getConfig().getConfigurationSection(path);
        return s == null ? List.of() : List.copyOf(s.getKeys(false));
    }
}
