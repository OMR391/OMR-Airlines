package com.omr.airlines;

import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** An aircraft that is currently made of display entities. */
final class Flight {
    private enum Mode { MANUAL, LAND, AUTO }
    private enum Stage { CLIMB, TURN, CRUISE, DESCEND }

    final Aircraft aircraft;
    private final OMRAirlines plugin;
    private final World world;
    private final List<BlockDisplay> displays = new ArrayList<>();
    final List<ArmorStand> seats = new ArrayList<>();   // index 0 is the pilot
    private final Set<Long> tickets = new HashSet<>();

    private final Vector pos;
    private double heading, pitch, roll, speed, vertical;
    private boolean grounded = true;
    private Mode mode = Mode.MANUAL;
    private Stage stage;
    private Location target;
    private double cruiseY;
    private int ticks;
    boolean closing;

    Flight(OMRAirlines plugin, Aircraft aircraft, World world) {
        this.plugin = plugin;
        this.aircraft = aircraft;
        this.world = world;
        this.pos = aircraft.homeOrigin();
        this.heading = aircraft.yaw;
    }

    void spawn() {
        updateTickets();
        Location at = pos.toLocation(world);
        for (Aircraft.Part p : aircraft.parts) {
            displays.add(world.spawn(at, BlockDisplay.class, d -> {
                d.setBlock(p.data());
                d.setPersistent(false);
                d.setTeleportDuration(2);
                d.setInterpolationDuration(2);
            }));
        }
        List<Vector> offsets = new ArrayList<>();
        offsets.add(aircraft.pilotSeat);
        int max = plugin.getConfig().getInt("passengers.max", 8);
        offsets.addAll(aircraft.seats.subList(0, Math.min(max, aircraft.seats.size())));
        for (Vector o : offsets) {
            seats.add(world.spawn(seatLocation(o), ArmorStand.class, s -> {
                s.setMarker(true);
                s.setInvisible(true);
                s.setGravity(false);
                s.setPersistent(false);
            }));
        }
        transform();
    }

    private Quaternionf rotation(double h, double p, double r) {
        return new Quaternionf()
                .rotateY((float) Math.toRadians(-h))
                .rotateX((float) Math.toRadians(-p))
                .rotateZ((float) Math.toRadians(r))
                .rotateY((float) Math.toRadians(aircraft.yaw));
    }

    private static Vector rotate(Quaternionf q, Vector v) {
        Vector3f out = q.transform(new Vector3f((float) v.getX(), (float) v.getY(), (float) v.getZ()));
        return new Vector(out.x, out.y, out.z);
    }

    private Location seatLocation(Vector offset) {
        double lift = plugin.getConfig().getDouble("passengers.seat-height-offset", 0.0);
        Location l = pos.clone().add(rotate(rotation(heading, pitch, roll), offset)).add(new Vector(0, lift, 0))
                .toLocation(world);
        l.setYaw((float) heading);
        return l;
    }

    private void transform() {
        Quaternionf q = rotation(heading, pitch, roll);
        for (int i = 0; i < displays.size(); i++) {
            Vector t = rotate(q, aircraft.offset(aircraft.parts.get(i)));
            BlockDisplay d = displays.get(i);
            d.setInterpolationDelay(0);
            d.setTransformation(new Transformation(new Vector3f((float) t.getX(), (float) t.getY(), (float) t.getZ()),
                    new Quaternionf(q), new Vector3f(1, 1, 1), new Quaternionf()));
        }
    }

    /** True if the bottom centre of any block would end up inside something solid. */
    private boolean blocked(Vector at, double h, double p, double r) {
        if (at.getY() < world.getMinHeight() || at.getY() + aircraft.sizeY >= world.getMaxHeight()) return true;
        if (!world.getWorldBorder().isInside(at.toLocation(world))) return true;
        if (!plugin.getConfig().getBoolean("collision.enabled", true)) return false;
        Quaternionf q = rotation(h, p, r);
        for (Aircraft.Part part : aircraft.parts) {
            Vector v = rotate(q, aircraft.offset(part).add(new Vector(0.5, 0.05, 0.5))).add(at);
            Block b = world.getBlockAt(v.getBlockX(), v.getBlockY(), v.getBlockZ());
            if (b.isLiquid() || !b.isPassable()) return true;
        }
        return false;
    }

    void land() {
        mode = Mode.LAND;
    }

    /** Vertical take-off, straight cruise, vertical landing. */
    void fly(Location destination) {
        target = destination.clone();
        cruiseY = Math.min(world.getMaxHeight() - aircraft.sizeY - 2,
                Math.max(pos.getY(), target.getY()) + plugin.getConfig().getDouble("autopilot.cruise-altitude", 40));
        stage = Stage.CLIMB;
        mode = Mode.AUTO;
    }

    boolean isStationary() {
        return grounded && Math.abs(speed) < 0.05;
    }

    Location location() {
        return pos.toLocation(world);
    }

    private static double approach(double value, double goal, double step) {
        return value < goal ? Math.min(goal, value + step) : Math.max(goal, value - step);
    }

    private static double wrap(double degrees) {
        double d = degrees % 360;
        return d > 180 ? d - 360 : d < -180 ? d + 360 : d;
    }

    void tick() {
        ticks++;
        FileConfiguration c = plugin.getConfig();
        double max = Math.min(20, c.getDouble("flight.max-speed", 12)) / 20;
        double reverse = c.getDouble("flight.reverse-speed", 2) / 20;
        double accel = c.getDouble("flight.acceleration", 3) / 400;
        double decel = c.getDouble("flight.deceleration", 4) / 400;
        double turnRate = c.getDouble("flight.turn-degrees-per-second", 30) / 20;
        double climb = Math.min(10, c.getDouble("flight.climb-speed", 5)) / 20;
        double descent = Math.min(10, c.getDouble("flight.descent-speed", 4)) / 20;
        double takeoff = c.getDouble("flight.takeoff-speed", 6) / 20;

        Player pilot = null;
        if (!seats.isEmpty()) {
            for (Entity e : seats.get(0).getPassengers()) if (e instanceof Player p) pilot = p;
        }
        Input in = pilot == null ? null : pilot.getCurrentInput();
        boolean any = in != null && (in.isForward() || in.isBackward() || in.isLeft() || in.isRight()
                || in.isJump() || in.isSneak());
        if (any && mode != Mode.MANUAL) {
            mode = Mode.MANUAL;
            pilot.sendActionBar(net.kyori.adventure.text.Component.text("Autopilot off - manual control"));
        }
        if (pilot == null && mode == Mode.MANUAL && !grounded) mode = Mode.LAND;

        double wantVertical = 0, turn = 0;
        if (mode == Mode.MANUAL) {
            if (in != null && in.isForward()) speed = approach(speed, max, accel);
            else if (in != null && in.isBackward()) speed = approach(speed, grounded ? -reverse : 0, decel);
            else if (grounded) speed = approach(speed, 0, decel);
            if (in != null) {
                if (in.isLeft()) turn -= turnRate;
                if (in.isRight()) turn += turnRate;
                if (in.isJump() && (!grounded || speed >= takeoff || c.getBoolean("flight.vertical-takeoff", false))) {
                    wantVertical = climb;
                }
                if (in.isSneak()) wantVertical = -descent;
            }
        } else if (mode == Mode.LAND) {
            speed = approach(speed, 0, decel);
            if (Math.abs(speed) < 0.1) wantVertical = -descent;
            if (grounded && speed == 0) mode = Mode.MANUAL;
        } else {
            double dx = target.getX() - pos.getX(), dz = target.getZ() - pos.getZ();
            double distance = Math.hypot(dx, dz);
            switch (stage) {
                case CLIMB -> {
                    speed = approach(speed, 0, decel);
                    wantVertical = climb;
                    if (pos.getY() >= cruiseY) stage = Stage.TURN;
                }
                case TURN -> {
                    double want = distance < 1 ? target.getYaw() : Math.toDegrees(Math.atan2(-dx, dz));
                    double error = wrap(want - heading);
                    turn = Math.max(-turnRate, Math.min(turnRate, error));
                    if (Math.abs(error) < 0.5) stage = distance < 1 ? Stage.DESCEND : Stage.CRUISE;
                }
                case CRUISE -> {
                    speed = approach(speed, Math.max(0.05, Math.min(max, distance / 30)), accel);
                    double want = Math.toDegrees(Math.atan2(-dx, dz));
                    turn = Math.max(-turnRate, Math.min(turnRate, wrap(want - heading)));
                    if (distance < 1) {
                        pos.setX(target.getX()).setZ(target.getZ());
                        speed = 0;
                        stage = Stage.TURN;
                    }
                }
                case DESCEND -> wantVertical = -descent;
            }
        }

        // Losing speed in the air makes the aircraft sink (manual flight only).
        if (mode == Mode.MANUAL && !grounded && wantVertical == 0 && speed < takeoff / 2
                && !c.getBoolean("flight.vertical-takeoff", false)) {
            wantVertical = -descent / 3;
        }
        vertical = approach(vertical, wantVertical, 0.02);

        // Attitude: nose follows climb, wings follow turns; both level on the ground.
        double newHeading = wrap(heading + turn);
        double pitchGoal = grounded || mode != Mode.MANUAL ? 0
                : (vertical > 0.01 ? 1 : vertical < -0.01 ? -1 : 0) * c.getDouble("flight.max-pitch", 12);
        double rollGoal = grounded || turn == 0 ? 0 : Math.signum(turn) * c.getDouble("flight.max-bank", 20);
        double newPitch = approach(pitch, pitchGoal, 1);
        double newRoll = approach(roll, rollGoal, 1.5);
        boolean moved = false, rotated = false;

        if (newHeading != heading || newPitch != pitch || newRoll != roll) {
            if (!blocked(pos, newHeading, newPitch, newRoll)) {
                heading = newHeading; pitch = newPitch; roll = newRoll;
                rotated = true;
            } else if (!blocked(pos, newHeading, 0, 0)) {
                heading = newHeading; pitch = 0; roll = 0;
                rotated = true;
            }
        }

        boolean stuck = false;
        if (speed != 0) {
            double rad = Math.toRadians(heading);
            Vector next = pos.clone().add(new Vector(-Math.sin(rad) * speed, 0, Math.cos(rad) * speed));
            if (!blocked(next, heading, pitch, roll)) {
                pos.copy(next);
                moved = true;
            } else {
                speed = 0;
                stuck = true;
            }
        }
        if (vertical != 0) {
            Vector next = pos.clone().add(new Vector(0, vertical, 0));
            if (!blocked(next, heading, pitch, roll)) {
                pos.copy(next);
                moved = true;
                if (vertical > 0) grounded = false;
            } else {
                if (vertical < 0) {
                    grounded = true;
                    if (mode == Mode.AUTO && stage == Stage.DESCEND) mode = Mode.MANUAL;
                } else {
                    stuck = true;
                }
                vertical = 0;
            }
        }
        // Rolled off a cliff or runway end: no longer grounded.
        if (grounded && moved && !blocked(pos.clone().add(new Vector(0, -0.3, 0)), heading, pitch, roll)) {
            grounded = false;
        }
        if (stuck && mode == Mode.AUTO) {
            mode = Mode.LAND;
            if (pilot != null) pilot.sendMessage("Autopilot found an obstacle and is landing here.");
        }

        if (moved || rotated) {
            updateTickets();
            if (rotated) transform();
            Location at = pos.toLocation(world);
            for (BlockDisplay d : displays) d.teleport(at);
            for (int i = 0; i < seats.size(); i++) {
                seats.get(i).teleport(seatLocation(i == 0 ? aircraft.pilotSeat : aircraft.seats.get(i - 1)));
            }
        }

        if (ticks % 10 == 0 && !isStationary()) {
            if (c.getBoolean("effects.sound", true)) {
                world.playSound(pos.toLocation(world), Sound.ENTITY_MINECART_RIDING, 1.5f, 0.6f);
            }
            if (c.getBoolean("effects.particles", true)) {
                world.spawnParticle(Particle.CLOUD, pos.toLocation(world), 8, 1, 0.3, 1, 0.01);
            }
        }
        if (pilot != null && ticks % 5 == 0) {
            pilot.sendActionBar(net.kyori.adventure.text.Component.text(String.format(
                    "Speed %.1f b/s | Height %.0f | %s", speed * 20, pos.getY(), grounded ? "ground" : "air")));
        }
    }

    private void updateTickets() {
        int r = (Math.max(aircraft.sizeX, aircraft.sizeZ) / 2 >> 4) + 1;
        Set<Long> wanted = new HashSet<>();
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                int cx = (pos.getBlockX() >> 4) + x, cz = (pos.getBlockZ() >> 4) + z;
                long key = (long) cx << 32 | (cz & 0xffffffffL);
                wanted.add(key);
                if (!tickets.contains(key)) world.addPluginChunkTicket(cx, cz, plugin);
            }
        }
        for (long key : tickets) {
            if (!wanted.contains(key) && !plugin.ticketInUse(this, world, key)) {
                world.removePluginChunkTicket((int) (key >> 32), (int) key, plugin);
            }
        }
        tickets.clear();
        tickets.addAll(wanted);
    }

    boolean holdsTicket(World w, long key) {
        return world.equals(w) && tickets.contains(key);
    }

    /** Ejects everyone to where they boarded (or beside a grounded aircraft) and removes all entities. */
    void close(NamespacedKey returnKey) {
        closing = true;
        for (ArmorStand seat : seats) {
            for (Entity e : List.copyOf(seat.getPassengers())) {
                if (e instanceof Player p) plugin.eject(this, p);
            }
            seat.remove();
        }
        displays.forEach(Entity::remove);
        for (long key : tickets) {
            if (!plugin.ticketInUse(this, world, key)) {
                world.removePluginChunkTicket((int) (key >> 32), (int) key, plugin);
            }
        }
        tickets.clear();
        seats.clear();
        displays.clear();
    }
}
