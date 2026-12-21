package com.omr.airlines;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** One registered aircraft: its saved blocks, seats and permissions. */
final class Aircraft {
    /** A block position relative to the minimum corner, with its block data. */
    record Part(int x, int y, int z, BlockData data) {}

    final String id;
    String world;
    int minX, minY, minZ, sizeX, sizeY, sizeZ;
    float yaw;                 // direction the nose points at home
    UUID owner;
    final Set<UUID> pilots = new HashSet<>();
    final List<Part> parts = new ArrayList<>();
    Vector pilotSeat;          // relative to the bottom centre
    final List<Vector> seats = new ArrayList<>();
    int keySerial = 1;
    boolean removed;           // true while the home blocks are not in the world

    private final File file;

    Aircraft(File folder, String id) {
        this.id = id;
        this.file = new File(folder, id + ".yml");
    }

    Vector homeOrigin() {
        return new Vector(minX + sizeX / 2.0, minY, minZ + sizeZ / 2.0);
    }

    Vector offset(Part p) {
        return new Vector(p.x() - sizeX / 2.0, p.y(), p.z() - sizeZ / 2.0);
    }

    boolean contains(Location l) {
        return l.getWorld().getName().equals(world)
                && l.getBlockX() >= minX && l.getBlockX() < minX + sizeX
                && l.getBlockY() >= minY && l.getBlockY() < minY + sizeY
                && l.getBlockZ() >= minZ && l.getBlockZ() < minZ + sizeZ;
    }

    /** Reads the blocks of the selection. Returns an error message, or null on success. */
    String capture(World w, int x1, int y1, int z1, int x2, int y2, int z2, int maxBlocks) {
        long volume = (long) (x2 - x1 + 1) * (y2 - y1 + 1) * (z2 - z1 + 1);
        if (volume > 200_000) return "Selection is too large.";
        world = w.getName();
        minX = x1; minY = y1; minZ = z1;
        sizeX = x2 - x1 + 1; sizeY = y2 - y1 + 1; sizeZ = z2 - z1 + 1;
        parts.clear();
        for (int y = 0; y < sizeY; y++) {
            for (int x = 0; x < sizeX; x++) {
                for (int z = 0; z < sizeZ; z++) {
                    Block b = w.getBlockAt(x1 + x, y1 + y, z1 + z);
                    if (b.getType().isAir()) continue;
                    if (b.getState() instanceof TileState) {
                        return "Unsupported block " + b.getType() + " at " + b.getX() + " " + b.getY() + " " + b.getZ()
                                + " (chests, signs, banners, beds... would lose data). Remove it first.";
                    }
                    parts.add(new Part(x, y, z, b.getBlockData()));
                    if (parts.size() > maxBlocks) return "Too many blocks (limit " + maxBlocks + ", see config.yml).";
                }
            }
        }
        return parts.isEmpty() ? "The selection contains only air." : null;
    }

    private Block homeBlock(World w, Part p) {
        return w.getBlockAt(minX + p.x(), minY + p.y(), minZ + p.z());
    }

    /** Removes the home blocks, but only if every one still matches the saved copy. */
    String removeFromWorld() {
        World w = Bukkit.getWorld(world);
        if (w == null) return "World is not loaded.";
        // Doors, levers, fence links etc. may change state: keep the current state.
        // Only a different block type counts as a changed structure.
        for (int i = 0; i < parts.size(); i++) {
            Part p = parts.get(i);
            Block block = homeBlock(w, p);
            if (block.getType() != p.data().getMaterial()) {
                return "Block changed at " + block.getX() + " " + block.getY() + " " + block.getZ()
                        + ": expected " + p.data().getMaterial() + ", found " + block.getType()
                        + ". Put it back, or delete and register again.";
            }
            parts.set(i, new Part(p.x(), p.y(), p.z(), block.getBlockData()));
        }
        removed = true;
        if (!save()) {
            removed = false;
            return "Could not save the aircraft file; nothing was removed.";
        }
        for (int i = parts.size() - 1; i >= 0; i--) {
            homeBlock(w, parts.get(i)).setType(Material.AIR, false);
        }
        return null;
    }

    /** Puts blocks back into free space only. Returns the number skipped, or -1 if the world is not loaded. */
    int restore() {
        World w = Bukkit.getWorld(world);
        if (w == null) return -1;
        int skipped = 0;
        for (Part p : parts) {
            Block b = homeBlock(w, p);
            if (b.getBlockData().matches(p.data())) continue;
            if (b.getType().isAir() || b.isReplaceable()) b.setBlockData(p.data(), false);
            else skipped++;
        }
        removed = skipped > 0;
        save();
        return skipped;
    }

    boolean save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("world", world);
        y.set("min", new Vector(minX, minY, minZ));
        y.set("size", new Vector(sizeX, sizeY, sizeZ));
        y.set("yaw", yaw);
        y.set("owner", owner == null ? null : owner.toString());
        y.set("pilots", pilots.stream().map(UUID::toString).toList());
        y.set("pilot-seat", pilotSeat);
        y.set("seats", seats);
        y.set("key-serial", keySerial);
        y.set("removed", removed);
        y.set("blocks", parts.stream()
                .map(p -> p.x() + ";" + p.y() + ";" + p.z() + ";" + p.data().getAsString()).toList());
        try {
            y.save(file);
            return true;
        } catch (IOException e) {
            Bukkit.getLogger().severe("[OMRAirlines] Could not save " + file + ": " + e.getMessage());
            return false;
        }
    }

    void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        world = y.getString("world");
        Vector min = y.getVector("min");
        Vector size = y.getVector("size");
        minX = min.getBlockX(); minY = min.getBlockY(); minZ = min.getBlockZ();
        sizeX = size.getBlockX(); sizeY = size.getBlockY(); sizeZ = size.getBlockZ();
        yaw = (float) y.getDouble("yaw");
        String o = y.getString("owner");
        owner = o == null ? null : UUID.fromString(o);
        y.getStringList("pilots").forEach(s -> pilots.add(UUID.fromString(s)));
        pilotSeat = y.getVector("pilot-seat");
        for (Object v : y.getList("seats", List.of())) seats.add((Vector) v);
        keySerial = y.getInt("key-serial", 1);
        removed = y.getBoolean("removed");
        for (String line : y.getStringList("blocks")) {
            String[] s = line.split(";", 4);
            parts.add(new Part(Integer.parseInt(s[0]), Integer.parseInt(s[1]), Integer.parseInt(s[2]),
                    Bukkit.createBlockData(s[3])));
        }
    }

    void deleteFile() {
        if (file.exists() && !file.delete()) Bukkit.getLogger().warning("[OMRAirlines] Could not delete " + file);
    }
}
