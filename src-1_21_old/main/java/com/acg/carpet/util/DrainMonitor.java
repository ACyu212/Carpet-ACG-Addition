package com.acg.carpet.util;

import com.acg.carpet.CarpetACGAdditionSettings;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.Collections;
import java.util.WeakHashMap;

/** Server thread only. No tickets, terrain scans or client-side timing. */
final class DrainMonitor {
    private static final DrainMonitor[] zones = new DrainMonitor[100];
    // Missing datapack dimensions may return next boot. Reserve the ID and round-trip
    // the original record without ticking it or stripping fields we don't recognize.
    private static final JsonElement[] unavailableZones = new JsonElement[zones.length];
    // Iterate only registered areas on the movement hot path, independent of their IDs.
    private static final DrainMonitor[] active = new DrainMonitor[zones.length];
    private static final Gson gson = new Gson();
    private static final int LIMIT = 4096;
    private static final int LEARN = 6, GRACE = 40, LAG = 3, CONFIRM = 20;
    // In staggered designs either row may leave first. Bound both orders
    // from the first flight, never from the latest candidate.
    private static final int LAUNCH_TIMEOUT = 60 * 20;
    private static final int DOCK_CONFIRM = 60;
    // Fix4 can wait over 100 ticks for the station to lower the last arrival.
    // Apply only to a verified row of station pushers, not to fault detection.
    private static final int TURNAROUND_WAIT = 10 * 20;
    private static final int REPORT_INTERVAL = 100;
    private static final int CARRIER_RANGE = 12;
    private static Path file;
    private static boolean dirty;
    private static int count;
    private static long tick;

    record Box(int id, String dimension, int x1, int y1, int z1, int x2, int y2, int z2, Integer sampleY) {
        boolean contains(BlockPos p) {
            return p.getX() >= x1 && p.getX() <= x2 && p.getY() >= y1 && p.getY() <= y2
                    && p.getZ() >= z1 && p.getZ() <= z2;
        }
        boolean overlaps(Box b) {
            return dimension.equals(b.dimension) && x1 <= b.x2 && x2 >= b.x1 && y1 <= b.y2
                    && y2 >= b.y1 && z1 <= b.z2 && z2 >= b.z1;
        }
    }

    // Axis = +/-1 (X) or +/-2 (Z). Store original positions to remove construction offsets.
    // The five original point columns remain readable by older versions.
    private record Saved(Box box, int axis, int[][] points, Integer lowStop, Integer highStop,
                         SavedMachine[] machines, Integer reportedRow, String failure,
                         Integer extreme, Integer legStart, String interruption, int[] facings,
                         int[][] suspects, boolean lowVerified, boolean highVerified, boolean split) {}
    private record SavedMachine(int size, int[] drivers, Fault fault, boolean legacy,
                                int downMoves, boolean pushFailed, int destination, int furthest, boolean needsDrop,
                                int[] faultPositions, boolean lost, boolean reversed,
                                Integer returnFrom, Integer lowDock, Integer highDock) {}
    private record Fault(int progress, int x, int y, int z, boolean dock) {
        BlockPos pos() { return new BlockPos(x, y, z); }
    }

    private static final class Point {
        final int x0, z0;
        BlockPos pos;
        Direction facing;
        boolean driver, blocked;
        int migrationMoves;
        int launchDistance;
        // Only populated while learning. A moving driver must carry the same
        // passenger from distinct locations before the relationship counts.
        IdentityHashMap<Point, Integer> pulls;
        Point parent = this;
        Machine machine;
        Point(int x, int z, BlockPos p) {
            x0 = x;
            z0 = z;
            pos = p;
        }

        int progress(int axis) {
            return Math.abs(axis) == 1 ? pos.getX() - x0 : pos.getZ() - z0;
        }

        boolean carriedBy(Point source, int motionAxis) {
            if (source == null || source == this) return false;
            if (pulls == null) pulls = new IdentityHashMap<>();
            int position = source.progress(motionAxis);
            Integer previous = pulls.get(source);
            if (previous == null) {
                if (pulls.size() < 16) pulls.put(source, position);
            } else if (previous != Integer.MIN_VALUE && previous != position) {
                pulls.put(source, Integer.MIN_VALUE);
                return true;
            }
            return false;
        }

        Point root() {
            Point p = this;
            while (p.parent != p) {
                p.parent = p.parent.parent;
                p = p.parent;
            }
            return p;
        }
    }

    private static final class Machine {
        final Point[] members;
        long last = tick, behindSince, pendingSince;
        int progress, minEdge, maxEdge;
        // Compare vertical displacement this leg, never absolute Y.
        int downMoves, shortfall;
        // Diagnostic only. Unlike downMoves, this spans the row's reversal.
        int departureDrop = -1;
        boolean pushFailed, missedDrop;
        long failedAt;
        boolean paused, uncertain;
        int missing;
        long suspectSince;
        boolean lost, reversed;
        // Optional per-machine travel evidence. Older saves start without it.
        Integer returnFrom, lowDock, highDock;
        boolean directionPending;
        Point suspect;
        Fault fault;
        // Optional in older saves. Only allocated for an active multi-point incident.
        int[] faultPositions;
        final int slot;
        // Clearing a warning re-arms detection. A repair remains open until
        // this machine reaches its original destination, even across a save.
        int destination, furthest;
        boolean needsDrop;
        Set<ServerPlayer> reminders;

        Machine(Point[] members, int slot) {
            this.slot = slot;
            this.members = members;
            for (Point p : members) p.machine = this;
        }

        boolean legacyStop() {
            return members.length == 1 && members[0].migrationMoves == LEARN + 2;
        }

        int leadingEdge(int sign) {
            return sign > 0 ? maxEdge : -minEdge;
        }

        void blockedDown() {
            if (!pushFailed) {
                pushFailed = true;
                failedAt = tick;
                dirty = true;
            }
        }

        void rearm() {
            fault = null;
            faultPositions = null;
            reminders = null;
            dirty = true;
        }

        void rememberPositions(int axis) {
            if (members.length == 1) return;
            faultPositions = new int[members.length];
            for (int i = 0; i < members.length; i++) faultPositions[i] = members[i].progress(axis);
        }

    }

    static void joined(ServerPlayer player) {
        for (int i = 0; i < count; i++) {
            DrainMonitor zone = active[i];
            BitSet received = zone.receipts.get(player.getUUID());
            Set<Fault> seen = new HashSet<>();
            for (Machine machine : zone.machines) {
                if (machine.fault == null || !seen.add(machine.fault)) continue;
                if (received != null && received.get(machine.slot)) continue;
                if (machine.reminders == null)
                    machine.reminders = Collections.newSetFromMap(new WeakHashMap<>());
                machine.reminders.add(player);
            }
        }
    }

    // Session only. Each machine owns one bit, including across legacy regrouping.
    // Forget the whole audience when the last repair finishes.
    private final LinkedHashMap<UUID, BitSet> receipts = new LinkedHashMap<>(16, 0.75f, true);
    // Only confirmed, motionless machines. Keep insertion order for co-op repairs.
    // Notification cooldown and arrival at the repair destination are independent.
    private final LinkedHashMap<Machine, ACGWorldEaterHelper.Alert> stalled = new LinkedHashMap<>();

    private BitSet receipt(ServerPlayer player) {
        BitSet bits = receipts.computeIfAbsent(player.getUUID(), ignored -> new BitSet());
        if (receipts.size() > 4096) receipts.pollFirstEntry();
        return bits;
    }

    private final Box box;
    private final ServerLevel level;
    private final Long2ObjectOpenHashMap<Point> at = new Long2ObjectOpenHashMap<>();
    // Exists only during automatic learning. No area or chunk scan.
    private Long2ObjectOpenHashMap<Point> tnt;
    private UUID learner;
    private String failure;
    private int axis, direction, paused;
    private boolean sampled, settled, atStation;
    private int extreme, legStart;
    private boolean haveFront, majorityDocked, rowReported;
    private Integer lowStop, highStop;
    private int stoppedAt;
    private long lastDockProbe = -1;
    private boolean stationPushers;
    private int[] distances;
    private Point[] tracks;
    private Machine[] machines = new Machine[0];
    private boolean extended, regroup;
    private long finishAt, lastReport;
    private long firstFlight = -1, stableAt;
    private boolean retriedLayer;
    private boolean movingTnt;
    private String waitingFor;
    private boolean overflow, outside;
    private String interruption;
    private boolean split, lowVerified, highVerified, stationUnknown, skippedProbe;
    private boolean partial, unsafe, partialTurn;
    private int pendingTurns;
    private int partialExtreme;
    private int sampledX, sampledZ;
    private LevelChunk sampledChunk;
    private long limitedSince, stableSince, nextProbe, lastHealth, splitSince;
    private String notified;
    private int lostCount;
    private boolean verifyingReload, recordMismatch;
    private static boolean disabled;
    private final List<BlockPos> suspects = new ArrayList<>();
    private final List<Point[]> late = new ArrayList<>();
    private final Long2ObjectOpenHashMap<Point> lateAt = new Long2ObjectOpenHashMap<>();
    private DrainMonitor(ServerLevel level, Box box) {
        this.level = level;
        this.box = box;
        if (box.sampleY == null) tnt = new Long2ObjectOpenHashMap<>();
    }

    static String dimension(ServerLevel level) {
        return level.dimension().location().toString();
    }

    static String learn(ServerLevel level, Box b) {
        return learn(level, b, null);
    }

    static String learn(ServerLevel level, Box b, ServerPlayer player) {
        if (file == null) return "监控存档不可用，请先检查日志";
        if (b.id < 1 || b.id >= zones.length) return "编号无效";
        if (unavailableZones[b.id] != null) return "该编号的维度暂不可用，已保留原记录，请使用其他编号";
        DrainMonitor old = zones[b.id];
        if (old != null && old.failure == null) return "编号已存在，请先 Clear";
        if (b.sampleY != null && (b.sampleY < b.y1 || b.sampleY > b.y2)) return "样本高度必须在选区内";
        if (Math.max(b.x2-b.x1, b.z2-b.z1) < LEARN) return "水平行程至少需要 6 格";
        for (DrainMonitor other : zones)
            if (other != null && other != old && other.box.overlaps(b)) return "与世吞 #" + other.box.id + " 的选区重叠";
        if (old != null) clear(b.id);
        zones[b.id] = new DrainMonitor(level, b);
        if (player != null) zones[b.id].learner = player.getUUID();
        active[count++] = zones[b.id];
        dirty = true;
        return null;
    }

    static boolean clear(int id) {
        if (zones[id] == null) return false;
        for (int i=0; i<count; i++) {
            if (active[i] != zones[id]) continue;
            active[i] = active[--count];
            active[count] = null;
            break;
        }
        zones[id] = null;
        dirty = true;
        return true;
    }

    static boolean exists(int id) {
        return zones[id] != null;
    }

    static Component clearFailure(int id) {
        if (file == null) return Component.literal(storageIssue());
        return unavailableZones[id] != null ? status(id) : Component.literal("找不到世吞 #" + id);
    }

    static String storageIssue() {
        if (file == null) return "监控存档不可用，无法确认历史故障，请检查日志。";
        for (JsonElement raw : unavailableZones)
            if (raw != null) return "部分维度暂不可用，故障名单不完整。";
        return null;
    }

    static Component status(int id) {
        if (unavailableZones[id] != null)
            return Component.literal("#" + id + " 维度暂不可用，已保留监控记录").withStyle(ChatFormatting.GRAY);
        return exists(id) ? zones[id].summary() : null;
    }

    record Entry(int id, String dimension, ACGWorldEaterHelper.Alert alert, boolean paused) {}
    record Page(int number, int pages, int total, boolean incomplete, List<Entry> entries) {}

    static Page faults(int requested) {
        final int size = 6;
        int total = 0;
        boolean incomplete = false;
        for (int i = 0; i < count; i++) {
            DrainMonitor zone = active[i];
            total += zone.stalled.size();
            if (zone.axis == 0 || zone.unavailable()) incomplete = true;
        }
        int pages = Math.max(1, (total + size - 1) / size);
        int number = Math.min(requested, pages);
        int skip = (number - 1) * size;
        List<Entry> entries = new ArrayList<>(size);
        for (DrainMonitor zone : zones) {
            if (zone == null) continue;
            if (skip >= zone.stalled.size()) {
                skip -= zone.stalled.size();
                continue;
            }
            for (var alert : zone.stalled.values()) {
                if (skip > 0) {
                    skip--;
                    continue;
                }
                entries.add(new Entry(zone.box.id, zone.box.dimension, alert, zone.unavailable()));
                if (entries.size() == size) break;
            }
            if (entries.size() == size) break;
        }
        return new Page(number, pages, total, incomplete, entries);
    }

    private boolean unavailable() {
        return outside || paused != 0 || !sampled || unsafe || stationUnknown || pendingTurns != 0 || !suspects.isEmpty();
    }

    private Component summary() {
        int waiting = 0;
        for (Machine m : machines) {
            if (m.destination != 0 && !stalled.containsKey(m)) waiting++;
        }
        int stuck = stalled.size();
        String state;
        ChatFormatting color = ChatFormatting.YELLOW;
        if (failure != null || overflow) {
            state = overflow ? "学习失败，请缩小选区" : failure;
            color = ChatFormatting.RED;
        } else if (axis == 0) {
            state = "学习中 · " + (waitingFor == null ? "等待出发" : waitingFor);
        } else if (unavailable()) {
            state = health() + (stuck == 0 ? "" : " · 待维修 " + stuck + " 台");
            color = ChatFormatting.YELLOW;
        } else if (stuck > 0) {
            state = "待维修 " + stuck + " 台";
            color = ChatFormatting.RED;
        } else if (split) {
            state = "异常停机 · 位置分散";
        } else if (settled && rowReported) {
            state = atStation ? "已停机" : "异常停机";
            color = atStation ? ChatFormatting.GRAY : ChatFormatting.GOLD;
        } else if (settled) {
            state = "已停稳，正在确认停机";
        } else if (waiting > 0) {
            state = Arrays.stream(machines).anyMatch(m -> m.destination != 0 && m.reversed)
                    ? "反向移动，等待核实 " + waiting + " 台" : "已复动，等待到站 " + waiting + " 台";
        } else {
            state = "运行中";
            color = ChatFormatting.GREEN;
        }
        String info = "选区 " + box.x1 + " " + box.y1 + " " + box.z1 + " 至 "
                + box.x2 + " " + box.y2 + " " + box.z2 + "\n"
                + (box.sampleY == null ? "自动识别" : "指定高度 " + box.sampleY)
                + " · 记录了 " + at.size() + " 个活塞"
                + (stuck == 0 && waiting == 0 ? "" : "\n途中卡住的排水机到站后才算修好")
                + (waiting == 0 ? "" : "\n等待确认修复 " + waiting + " 台");
        String counts = axis == 0 ? "" : " · 排水机 " + machines.length + " 台";
        if (axis != 0 && Arrays.stream(tracks).anyMatch(p -> p.migrationMoves > 0))
            counts += "（旧档含未分组点，数量待核实）";
        return Component.literal("#" + box.id + " " + ACGWorldEaterHelper.worldName(box.dimension) + "  ")
                .append(Component.literal(state).withStyle(color)).append(counts)
                .withStyle(s -> s.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(info))));
    }

    // Primitive keys avoid allocating a map entry per block movement.
    private static long key(BlockPos p) {
        return ((long)p.getX() << 38) | (((long)p.getZ() & 0x3ffffffL) << 12) | (p.getY() & 4095);
    }

    static void blocked(ServerLevel level, BlockPos driver, PistonStructureResolver resolver) {
        for (int i = 0; i < count; i++) {
            DrainMonitor m = active[i];
            if (m.level != level || m.axis == 0 || !m.box.contains(driver)) continue;
            Point p = m.at.get(key(driver));
            if (p != null && p.driver) p.blocked = true;
            if (resolver.getPushDirection() == Direction.DOWN) {
                // The station driver may be external. Only associate machines
                // actually visited by the resolver before the obstruction.
                var pushed = resolver.getToPush();
                for (int j = 0; j < pushed.size(); j++) {
                    Point touched = m.at.get(key(pushed.get(j)));
                    if (touched != null) touched.machine.blockedDown();
                }
            }
            return;
        }
    }

    private void moveTnt(BlockPos driver, BlockPos from, BlockPos to) {
        if (!box.contains(to)) return;
        Point charge = tnt.remove(key(from));
        if (charge == null) {
            if (from.getY() != to.getY()) return;
            if (at.size() + tnt.size() >= LIMIT) {
                failLearning("学习候选点过多");
                return;
            }
            charge = new Point(from.getX(), from.getZ(), to.immutable());
        } else {
            charge.pos = to.immutable();
        }
        if (from.getY() == to.getY())
            charge.carriedBy(at.get(key(driver)), from.getX() != to.getX() ? 1 : 2);
        tnt.put(key(to), charge);
        observeLaunch(charge, true);
    }

    private long learnDeadline() {
        return firstFlight + LAUNCH_TIMEOUT;
    }

    // The first row to leave can be a bomber. Wake up when another candidate
    // starts travelling, not on every step of the row already in flight.
    private void observeLaunch(Point p, boolean charge) {
        int travel = Math.max(Math.abs(p.progress(1)), Math.abs(p.progress(2)));
        if (travel <= p.launchDistance || travel > LEARN) return;
        p.launchDistance = travel;
        if (travel == LEARN) {
            if (firstFlight < 0) firstFlight = tick;
            if (charge) movingTnt = true;
        }
        if (firstFlight < 0) return;
        stableAt = tick + GRACE;
        finishAt = Math.min(stableAt, learnDeadline());
        waitingFor = "等待出站队列稳定";
    }

    static void moved(ServerLevel level, BlockPos driver, PistonMovingBlockEntity moving) {
        if (count == 0 || !CarpetACGAdditionSettings.worldEater) return;
        var state = moving.getMovedState();
        boolean charge = state.is(Blocks.TNT);
        if (!charge && !state.is(Blocks.STICKY_PISTON)) return;
        BlockPos to = moving.getBlockPos();
        BlockPos from = null;
        for (int i=0; i<count; i++) {
            DrainMonitor m = active[i];
            if (m.level != level || m.overflow || m.failure != null || (charge && m.tnt == null)) continue;
            if (from == null) from = to.relative(moving.getMovementDirection().getOpposite());
            if (!m.box.contains(from)) continue;
            if (charge) m.moveTnt(driver, from, to);
            else m.move(driver, from, to, state.getValue(PistonBaseBlock.FACING));
            return;
        }
    }

    private void move(BlockPos driver, BlockPos from, BlockPos to, Direction facing) {
        Point p = at.get(key(from));
        if (p == null && axis != 0) {
            if (!lateAt.isEmpty()) moveLate(driver, from, to, facing);
            return;
        }
        if (!box.contains(to) || at.containsKey(key(to))) {
            if (p != null && axis != 0 && !outside) {
                interruption = (box.contains(to) ? "跟踪坐标冲突" : "排水机越界") + " [" + from.toShortString()
                        + "] → [" + to.toShortString() + "]，请重新选区学习";
                outside = dirty = true;
            }
            return;
        }
        if (p == null) {
            if (axis != 0 || from.getY()!=to.getY()
                    || (box.sampleY != null && Math.abs(from.getY()-box.sampleY) > 2)) return;
            if (at.size() + (tnt == null ? 0 : tnt.size()) >= LIMIT) {
                if (tnt != null) {
                    failLearning("学习候选点过多");
                    return;
                }
                overflow = true;
                ACGLog.warn("世吞 #" + box.id + " 学习超限");
                return;
            }
            p = new Point(from.getX(), from.getZ(), to.immutable());
        } else {
            at.remove(key(from));
            p.pos = to.immutable();
        }
        at.put(key(to), p);
        if (p.facing == null) p.facing = facing;
        if (axis == 0) {
            if (from.getY() == to.getY())
                p.carriedBy(at.get(key(driver)), from.getX() != to.getX() ? 1 : 2);
            if (tnt != null) observeLaunch(p, false);
            else if (finishAt == 0 && Math.max(Math.abs(p.progress(1)), Math.abs(p.progress(2))) >= LEARN)
                finishAt = tick + GRACE;
        } else {
            // Legacy saves did not store the driver graph. Observe only the
            // first few horizontal movements of each old base as it resumes.
            if (p.migrationMoves > 0 && from.getY() == to.getY()) {
                if (p.carriedBy(at.get(key(driver)), axis)) regroup = true;
                if (--p.migrationMoves == 0) regroup = true;
            }
            p.blocked = false;
            Machine machine = p.machine;
            // A minority may leave a station before the median turns around.
            int delta = Math.abs(axis) == 1 ? to.getX() - from.getX() : to.getZ() - from.getZ();
            if (delta * direction < 0 && machine.returnFrom == null && machine.destination == 0)
                machine.returnFrom = p.progress(axis) - delta;
            if (machine.destination != 0 && machine.members.length == 1 && from.getY() == to.getY())
                machine.reversed = (Math.abs(axis) == 1 ? to.getX() - from.getX() : to.getZ() - from.getZ()) * machine.destination < 0;
            if (from.getY() != to.getY()) {
                machine.downMoves = Math.max(0, machine.downMoves + from.getY() - to.getY());
                if (machine.departureDrop >= 0)
                    machine.departureDrop = Math.max(0, machine.departureDrop + from.getY() - to.getY());
            }
            // A repair can move just the nose of a sweeper. Follow its marker
            // without starting another incident until the chassis moves.
            if (!outside && !machine.lost && !machine.uncertain && p.facing == facing
                    && (machine.members.length == 1 || machine.fault == null
                    || (from.getY() > to.getY() && machine.downMoves >= machine.members.length))) {
                if (!stalled.isEmpty()) stalled.remove(machine);
                if (machine.fault != null) machine.rearm();
                machine.pushFailed = false;
            } else {
                var alert = stalled.get(machine);
                if (alert != null && alert.pos().equals(from))
                    stalled.put(machine, new ACGWorldEaterHelper.Alert(p.pos, alert.reason(), alert.repair()));
            }
            machine.last = tick;
            stationUnknown = false;
            lastDockProbe = -1;
            if (split) split = false;
            machine.pendingSince = 0;
            dirty = true;
        }
    }

    private void groupByDriver() {
        // Keep only repeated links between bases with matching net travel.
        // Shared speed or proximity alone is insufficient for adjacent machines.
        for (Point p : tracks) {
            if (p.pulls == null) continue;
            for (var entry : p.pulls.entrySet()) {
                Point driver = entry.getKey();
                if (entry.getValue() != Integer.MIN_VALUE || at.get(key(driver.pos)) != driver
                        || (tnt != null && !isFlying(driver))
                        || Math.abs(p.progress(axis) - driver.progress(axis)) > 1) continue;
                driver.driver = true;
                p.root().parent = driver.root();
            }
            if (tnt == null && p.migrationMoves == 0) p.pulls = null;
        }
        regroup = false;
        var groups = new LinkedHashMap<Point, ArrayList<Point>>();
        for (Point p : tracks) groups.computeIfAbsent(p.root(), k -> new ArrayList<>()).add(p);
        machines = new Machine[groups.size()];
        int i = 0;
        for (var members : groups.values()) {
            Machine previous = members.getFirst().machine;
            if (previous != null && previous.members.length == members.size()) {
                machines[i++] = previous;
                continue;
            }
            // New links only join moving assemblies. Preserve an outstanding
            // incident from a stationary member until the merged machine moves.
            Machine incident = null;
            Machine repair = null;
            for (Point p : members) {
                if (p.machine != null) stalled.remove(p.machine);
                if (p.machine != null && p.machine.fault != null) incident = p.machine;
                if (p.machine != null && p.machine.destination != 0) repair = p.machine;
            }
            Machine owner = incident != null ? incident : previous;
            Machine machine = new Machine(members.toArray(Point[]::new), owner == null ? i : owner.slot);
            if (incident != null) {
                machine.fault = incident.fault;
                machine.reminders = incident.reminders;
                repair = incident;
            }
            if (repair != null) {
                machine.destination = repair.destination;
                machine.furthest = repair.furthest;
                machine.needsDrop = repair.needsDrop;
            }
            machines[i++] = machine;
        }
    }

    private void notice(String message) {
        if (learner == null) return;
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(learner);
        if (player != null) player.sendSystemMessage(Component.literal(message));
        learner = null;
    }

    private void failLearning(String reason) {
        failure = "自动识别失败，" + reason + "。请检查选区和开机状态，或用原编号重试 Learn，末尾加上排水机高度";
        axis = 0;
        finishAt = 0;
        at.clear();
        tnt = null;
        tracks = null;
        distances = null;
        machines = new Machine[0];
        dirty = true;
        String text = "世吞 #" + box.id + " " + failure;
        ACGLog.warn(text);
        notice(text);
    }

    private boolean isFlying(Point p) {
        return Math.abs(p.progress(axis)) >= LEARN && p.progress(3 - Math.abs(axis)) == 0;
    }

    // Keep all positions and repeated mechanical links, even for a sweeper
    // that has only travelled one block. Discard only the provisional grouping.
    private boolean waitForLaunch(String stage) {
        if (tick >= learnDeadline()) {
            failLearning("等待超时，" + stage);
            return false;
        }
        if (tracks != null) {
            for (Point p : tracks) {
                p.machine = null;
                p.parent = p;
                p.driver = false;
            }
            tracks = null;
            machines = new Machine[0];
        }
        axis = 0;
        waitingFor = stage;
        finishAt = learnDeadline(); // observeLaunch can wake us earlier.
        return false;
    }

    // The TNT must have travelled with a moving assembly. Prefer a repeated
    // mechanical link. Some designs put the charge on a separate carriage;
    // use matching displacement and a short initial separation as a fallback.
    private Machine carrier(Point charge) {
        if (charge.pulls != null) {
            for (var e : charge.pulls.entrySet()) {
                Point driver = e.getKey();
                if (e.getValue() == Integer.MIN_VALUE && driver.machine != null
                        && Math.abs(charge.progress(axis) - driver.progress(axis)) <= 1)
                    return driver.machine;
            }
        }
        Machine best = null;
        int nearest = CARRIER_RANGE + 1;
        for (Point p : tracks) {
            if (Math.abs(charge.progress(axis) - p.progress(axis)) > 1) continue;
            int distance = Math.abs(charge.x0 - p.x0) + Math.abs(charge.z0 - p.z0)
                    + Math.abs(charge.pos.getY() - p.pos.getY());
            if (distance < nearest) {
                nearest = distance;
                best = p.machine;
            } else if (distance == nearest && best != p.machine) best = null;
        }
        return best;
    }

    // A side bomber can have a separate drive below its TNT carriage. Only
    // discount a higher outlier if the SAME base stays near a confirmed charge
    // at both ends of the sample. Never remove a member of the lowest row.
    private boolean followsCharge(Machine m, List<Point> charges, int lowestTop) {
        for (Point p : m.members) {
            int y = p.pos.getY();
            for (Point charge : charges) {
                int dy = charge.pos.getY() - y;
                if (dy <= 0 || dy >= y - lowestTop || dy > CARRIER_RANGE) continue;
                int travel = p.progress(axis), other = charge.progress(axis);
                if (Integer.signum(travel) != Integer.signum(other) || Math.abs(travel - other) > LAG) continue;
                if (dy + Math.abs(p.x0 - charge.x0) + Math.abs(p.z0 - charge.z0) <= CARRIER_RANGE
                        && p.pos.distManhattan(charge.pos) <= CARRIER_RANGE) return true;
            }
        }
        return false;
    }

    // Four horizontal bases in three layers, plus an optional upper drive.
    // Only compare lateral positions: the two halves can be out of phase.
    private Point sweeperBase(Machine m) {
        if (m.members.length < 4 || m.members.length > 5) return null;
        Point base = m.members[0];
        for (Point p : m.members) if (p.pos.getY() < base.pos.getY()) base = p;
        int pair = 0, middle = 0, top = 0;
        for (Point p : m.members) {
            int dy = p.pos.getY() - base.pos.getY();
            if (dy > 2) continue;
            int span = Math.abs(lateral(p) - lateral(base));
            if (span > 1) return null;
            if (dy == 0 && span == 1) pair++;
            if (dy == 1) middle++;
            if (dy == 2) top++;
        }
        return pair == 1 && middle == 1 && top == 1 ? base : null;
    }

    private int lateral(Point p) {
        return Math.abs(axis) == 1 ? p.z0 : p.x0;
    }

    // Trenchless machines can carry a second repeated drive well below the
    // TNT. Require a matching row, not just a difference in height.
    private boolean pairedRow(List<Machine> sweepers, List<Machine> upper, int sign) {
        int n = sweepers.size();
        if (n < 3 || upper.size() != n) return false;
        int[] low = new int[n], high = new int[n];
        for (int i = 0; i < n; i++) {
            Point base = sweeperBase(sweepers.get(i));
            Machine extra = upper.get(i);
            if (base == null || extra.members.length < 2 || extra.members.length > 3) return false;
            low[i] = lateral(base);
            high[i] = lateral(extra.members[0]);
            for (Point p : extra.members) {
                if (Integer.signum(p.progress(axis)) != sign
                        || p.pos.getY() - base.pos.getY() < LEARN) return false;
            }
        }
        Arrays.sort(low);
        Arrays.sort(high);
        for (int i = 0; i < n; i++) {
            if (Math.abs(low[i] - high[i]) > 3 || (i > 0 && low[i] - low[i-1] < 4)) return false;
        }
        return true;
    }

    // Coordinates in the launch row. Only the lateral offset may differ
    // between copies. Retain the sampled height and the original axial line.
    private BlockPos launchBase(Point p, int origin) {
        return new BlockPos(lateral(p) - origin, p.pos.getY(), Math.abs(axis) == 1 ? p.x0 : p.z0);
    }

    // A blocked unit may have moved only a couple of blocks. Never let it
    // vote for the axis, the bomber layer or the shape used to recover it.
    private void includeShortLaunches(List<Machine> row, Iterable<Point> pool) {
        if (row.size() < 3) return;
        int sign = Integer.signum(axis);
        var candidates = new HashMap<BlockPos, Point>();
        for (Point p : pool) {
            int travel = p.progress(axis) * sign;
            if (travel <= 0 || travel >= LEARN || p.progress(3 - Math.abs(axis)) != 0) continue;
            BlockPos key = launchBase(p, 0);
            // A collision makes this origin ambiguous even if one copy fits.
            if (candidates.containsKey(key)) candidates.put(key, null);
            else candidates.put(key, p);
        }
        if (candidates.isEmpty()) return;
        var counts = new HashMap<List<BlockPos>, Integer>();
        List<BlockPos> shape = null;
        for (Machine m : row) {
            if (m.members.length < 4 || m.members.length > 16) continue;
            int start = Arrays.stream(m.members).mapToInt(this::lateral).min().orElseThrow();
            var bases = Arrays.stream(m.members).map(p -> launchBase(p, start)).sorted().toList();
            if (counts.merge(bases, 1, Integer::sum) > row.size() / 2) {
                shape = bases;
                break;
            }
        }
        if (shape == null) return;
        BlockPos anchor = shape.getFirst();
        // Filtering out bombers leaves gaps in the original receipt slots.
        int nextSlot = machines.length;
        for (var entry : candidates.entrySet()) {
            BlockPos key = entry.getKey();
            if (key.getY() != anchor.getY() || key.getZ() != anchor.getZ()) continue;
            int shift = key.getX() - anchor.getX();
            var matched = new ArrayList<Point>(shape.size());
            int min = LEARN, max = 0;
            for (BlockPos base : shape) {
                Point p = candidates.get(base.offset(shift, 0, 0));
                if (p == null || p.machine != null) break;
                int distance = p.progress(axis) * sign;
                min = Math.min(min, distance);
                max = Math.max(max, distance);
                matched.add(p);
            }
            if (matched.size() != shape.size() || max - min > 1) continue;
            // Require actual carriage within this copy, not just proximity.
            boolean linked = false;
            for (Point p : matched) {
                if (p.pulls == null) continue;
                for (Point driver : p.pulls.keySet()) {
                    if (matched.contains(driver)) {
                        driver.driver = true;
                        linked = true;
                    }
                }
            }
            if (linked) row.add(new Machine(matched.toArray(Point[]::new), nextSlot++));
        }
        // End modules may be narrower than the interior. A different shape
        // needs its own repeated carriage graph, not just a shared velocity.
        includeLinkedEnds(row, candidates, shape, sign, nextSlot);
    }

    private void includeLinkedEnds(List<Machine> row, HashMap<BlockPos, Point> candidates,
                                   List<BlockPos> shape, int sign, int slot) {
        int left = Integer.MAX_VALUE, right = Integer.MIN_VALUE;
        for (Machine m : row) for (Point p : m.members) {
            left = Math.min(left, lateral(p));
            right = Math.max(right, lateral(p));
        }
        int width = 1 + shape.stream().mapToInt(BlockPos::getX).max().orElseThrow();
        int bottom = shape.stream().mapToInt(BlockPos::getY).min().orElseThrow();
        int top = shape.stream().mapToInt(BlockPos::getY).max().orElseThrow();
        int near = shape.stream().mapToInt(BlockPos::getZ).min().orElseThrow() - 1;
        int far = shape.stream().mapToInt(BlockPos::getZ).max().orElseThrow() + 1;
        // A template can match the entire core yet omit the outer carriage.
        // Attach passengers only to an already matched short core, never to
        // another passenger. One repeated link must corroborate each side.
        var wings = new IdentityHashMap<Machine, List<Point>>();
        Set<Machine> supported = new HashSet<>();
        int firstShort = machines.length;
        for (Point p : candidates.values()) {
            if (p == null || p.machine != null || p.pulls == null) continue;
            int lateral = lateral(p);
            int distance = Math.max(left - lateral, lateral - right);
            if (distance <= 0 || distance > width || p.pos.getY() < bottom || p.pos.getY() > top) continue;
            int origin = Math.abs(axis) == 1 ? p.x0 : p.z0;
            if (origin < near || origin > far) continue;
            Machine owner = null;
            boolean repeated = false;
            for (var link : p.pulls.entrySet()) {
                Point driver = link.getKey();
                if (driver.machine == null || driver.machine.slot < firstShort
                        || (owner != null && driver.machine != owner)) {
                    owner = null;
                    break;
                }
                owner = driver.machine;
                repeated |= link.getValue() == Integer.MIN_VALUE;
            }
            if (owner == null || p.progress(axis) * sign < 2) continue;
            var chunk = level.getChunkSource().getChunkNow(p.pos.getX() >> 4, p.pos.getZ() >> 4);
            if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)) continue;
            var state = chunk.getBlockState(p.pos);
            if (!state.is(Blocks.STICKY_PISTON) || state.getValue(PistonBaseBlock.FACING) != p.facing) continue;
            wings.computeIfAbsent(owner, k -> new ArrayList<>()).add(p);
            if (repeated) supported.add(owner);
        }
        for (int i = 0; i < row.size(); i++) {
            Machine core = row.get(i);
            if (!supported.contains(core)) continue;
            var extra = wings.get(core);
            if (core.members.length + extra.size() > 16) continue;
            var points = new ArrayList<>(Arrays.asList(core.members));
            points.addAll(extra);
            int min = LEARN, max = 0;
            for (Point p : points) {
                min = Math.min(min, sign * p.progress(axis));
                max = Math.max(max, sign * p.progress(axis));
            }
            if (max - min > 1) continue;
            points.subList(core.members.length, points.size()).sort(Comparator.comparingLong(p -> key(p.pos)));
            row.set(i, new Machine(points.toArray(Point[]::new), core.slot));
        }
        Set<Point> ends = new HashSet<>();
        for (var entry : candidates.entrySet()) {
            Point p = entry.getValue();
            BlockPos origin = entry.getKey();
            if (p == null || p.machine != null || origin.getY() < bottom || origin.getY() > top
                    || origin.getZ() < near || origin.getZ() > far) continue;
            int offset = Math.max(left - origin.getX(), origin.getX() - right);
            if (offset > 0 && offset <= 2 * width) ends.add(p);
        }
        Set<Point> repeated = new HashSet<>();
        for (Point p : ends) {
            if (p.pulls == null) continue;
            for (var link : p.pulls.entrySet()) {
                Point driver = link.getKey();
                if (!ends.contains(driver)) continue;
                p.root().parent = driver.root();
                if (link.getValue() == Integer.MIN_VALUE) {
                    driver.driver = true;
                    repeated.add(driver);
                }
            }
        }
        var components = new HashMap<Point, List<Point>>();
        for (Point p : ends) components.computeIfAbsent(p.root(), k -> new ArrayList<>()).add(p);
        for (var group : components.values()) {
            if (group.size() < 4 || group.size() > 16) continue;
            int min = LEARN, max = 0;
            boolean valid = true;
            for (Point p : group) {
                int progress = p.progress(axis) * sign;
                min = Math.min(min, progress);
                max = Math.max(max, progress);
                var chunk = level.getChunkSource().getChunkNow(p.pos.getX() >> 4, p.pos.getZ() >> 4);
                if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)
                        || !chunk.getBlockState(p.pos).is(Blocks.STICKY_PISTON)) valid = false;
            }
            if (!valid || max - min > 1) continue;
            group.sort(Comparator.comparingLong(p -> key(p.pos)));
            if (min >= 2 && group.stream().anyMatch(repeated::contains)) {
                row.add(new Machine(group.toArray(Point[]::new), slot++));
            } else {
                Point first = group.getFirst();
                suspects.add(new BlockPos(first.x0, first.pos.getY(), first.z0));
                late.add(group.toArray(Point[]::new));
                for (Point p : group) {
                    p.pulls = null;
                    lateAt.put(key(p.pos), p);
                }
            }
        }
    }

    private boolean selectSweepers() {
        Set<Machine> bombers = new HashSet<>();
        List<Point> charges = new ArrayList<>();
        int ceiling = Integer.MAX_VALUE;
        for (Point charge : tnt.values()) {
            if (!isFlying(charge)) continue;
            Machine bomber = carrier(charge);
            if (bomber == null) return waitForLaunch("无法确认移动 TNT 所属的机构");
            charges.add(charge);
            if (bombers.add(bomber)) {
                for (Point p : bomber.members) ceiling = Math.min(ceiling, p.pos.getY());
            }
        }
        if (bombers.isEmpty()) return waitForLaunch("未确认携带 TNT 的轰炸机");
        ArrayList<Machine> lower = new ArrayList<>();
        int lowestTop = Integer.MAX_VALUE;
        for (Machine m : machines) {
            if (bombers.contains(m)) continue;
            int bottom = Integer.MAX_VALUE, top = Integer.MIN_VALUE;
            for (Point p : m.members) {
                bottom = Math.min(bottom, p.pos.getY());
                top = Math.max(top, p.pos.getY());
            }
            if (bottom >= ceiling) continue;
            if (top >= ceiling) {
                failLearning("下层机构跨越轰炸机高度");
                return false;
            }
            lowestTop = Math.min(lowestTop, top);
            lower.add(m);
        }
        int sign = 0;
        ArrayList<Machine> sweepers = new ArrayList<>();
        ArrayList<Machine> upper = new ArrayList<>();
        for (Machine m : lower) {
            boolean higher = true;
            for (Point p : m.members) if (p.pos.getY() <= lowestTop + 1) {
                higher = false;
                break;
            }
            if (higher) {
                if (!followsCharge(m, charges, lowestTop)) upper.add(m);
                continue;
            }
            int travel = Integer.signum(m.members[0].progress(axis));
            if (sign != 0 && sign != travel) {
                failLearning("下层机构的运动方向不一致");
                return false;
            }
            sign = travel;
            sweepers.add(m);
        }
        if (sweepers.isEmpty()) return waitForLaunch("未找到独立的下层排水机");
        // V4.0's two-base escorts launch before any of the actual sweepers.
        if (sweepers.stream().allMatch(m -> m.members.length <= 2
                && followsCharge(m, charges, level.dimensionType().minY() - CARRIER_RANGE)))
            return waitForLaunch("仅发现轰炸机随行机构，等待底排出站");
        if (!upper.isEmpty() && !pairedRow(sweepers, upper, sign)) {
            // Allow one additional phase of movement for staggered escorts.
            // Keep the original deadline and never discard a conflicting row.
            boolean retry = !retriedLayer;
            retriedLayer = true;
            waitForLaunch("下层机构的高度不一致");
            if (retry && failure == null) finishAt = Math.min(learnDeadline(), tick + GRACE);
            return false;
        }
        if (sweepers.size() < charges.size() && sweepers.stream().allMatch(m -> sweeperBase(m) != null))
            return waitForLaunch("底排数量不足，请确认排水机均已出站");
        axis = Math.abs(axis) * sign;
        includeShortLaunches(sweepers, at.values());
        acceptRow(sweepers);
        return true;
    }

    private void acceptRow(List<Machine> row) {
        machines = row.toArray(Machine[]::new);
        at.clear();
        for (Machine m : machines) for (Point p : m.members) {
            p.pulls = null;
            at.put(key(p.pos), p);
        }
        tracks = at.values().toArray(Point[]::new);
        tnt = null;
    }

    // Probe only one pitch beyond known modules. A match stays out of the vote until
    // its own observed travel (and, for multi-point groups, carriage) corroborates it.
    private void checkCoverage() {
        if (machines.length < 3 || tracks.length + lateAt.size() >= LIMIT) return;
        var layouts = new HashMap<List<BlockPos>, List<Integer>>();
        Set<Long> occupied = new HashSet<>();
        for (Machine m : machines) {
            for (Point p : m.members) occupied.add(key(new BlockPos(p.x0, p.pos.getY(), p.z0)));
            if (m.members.length > 16 || m.members.length == 0) continue;
            int base = Arrays.stream(m.members).mapToInt(this::lateral).min().orElseThrow();
            var layout = Arrays.stream(m.members).map(p -> launchBase(p, base)).sorted().toList();
            layouts.computeIfAbsent(layout, l -> new ArrayList<>()).add(base);
        }
        for (Machine m : machines) {
            if (m.members.length > 16) continue;
            int base = Arrays.stream(m.members).mapToInt(this::lateral).min().orElseThrow();
            var sorted = Arrays.stream(m.members).sorted(Comparator.comparing(p -> launchBase(p, base))).toList();
            var starts = layouts.get(sorted.stream().map(p -> launchBase(p, base)).toList());
            if (starts.size() < 3 || starts.size() <= machines.length / 2) continue;
            // A module missing one point can locate an interval, but cannot
            // define the template or relax the physical match for a new one.
            if (sorted.size() >= 4) {
                var shape = sorted.stream().map(p -> launchBase(p, base)).toList();
                for (Machine other : machines) {
                    if (other.members.length != sorted.size() - 1) continue;
                    int min = Arrays.stream(other.members).mapToInt(this::lateral).min().orElseThrow();
                    int match = 0, origin = 0;
                    for (int shift : shape.stream().mapToInt(BlockPos::getX).distinct().toArray()) {
                        int start = min - shift;
                        if (Arrays.stream(other.members).allMatch(p -> shape.contains(launchBase(p, start)))) {
                            match++;
                            origin = start;
                        }
                    }
                    if (match == 1 && !starts.contains(origin)) starts.add(origin);
                }
            }
            Collections.sort(starts);
            var steps = new HashMap<Integer, Integer>();
            int pitch = 0;
            for (int i = 1; i < starts.size(); i++) {
                int step = starts.get(i) - starts.get(i-1);
                if (step > 0 && steps.merge(step, 1, Integer::sum) * 2 > starts.size() - 1) pitch = step;
            }
            if (pitch == 0) return;
            Set<Integer> tested = new HashSet<>(starts);
            for (int origin : starts) for (int side = -1; side <= 1; side += 2) {
                int target = origin + side * pitch;
                if (!tested.add(target)) continue;
                if (lateAt.size() + sorted.size() + tracks.length > LIMIT) return;
                // A stalled module may still be above the row's first horizontal
                // launch. Only a complete multi-base shape can justify this hint.
                int rise = sorted.size() >= 4 ? 2 : 0;
                for (int dy = 0; dy <= rise; dy++) {
                    Point[] copy = stationaryCopy(sorted, target - base, dy, occupied);
                    if (copy == null) continue;
                    suspects.add(copy[0].pos);
                    late.add(copy);
                    for (Point q : copy) lateAt.put(key(q.pos), q);
                    break;
                }
            }
            return;
        }
    }

    private Point[] stationaryCopy(List<Point> layout, int shift, int dy, Set<Long> occupied) {
        Point[] copy = new Point[layout.size()];
        int n = 0;
        for (Point p : layout) {
            BlockPos pos = new BlockPos(p.x0, p.pos.getY() + dy, p.z0)
                    .relative(Math.abs(axis) == 1 ? Direction.SOUTH : Direction.EAST, shift);
            long id = key(pos);
            if (!box.contains(pos) || occupied.contains(id) || at.containsKey(id) || lateAt.containsKey(id)) return null;
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)) return null;
            var state = chunk.getBlockState(pos);
            if (!state.is(Blocks.STICKY_PISTON) || state.getValue(PistonBaseBlock.FACING) != p.facing) return null;
            Point q = new Point(pos.getX(), pos.getZ(), pos);
            q.facing = p.facing;
            copy[n++] = q;
        }
        return copy;
    }

    private void moveLate(BlockPos driver, BlockPos from, BlockPos to, Direction facing) {
        Point p = lateAt.get(key(from));
        if (p == null || p.facing != facing || !box.contains(to) || lateAt.containsKey(key(to))
                || at.containsKey(key(to))) return;
        lateAt.remove(key(from));
        p.pos = to.immutable();
        lateAt.put(key(to), p);
        if (from.getY() == to.getY()) p.carriedBy(lateAt.get(key(driver)), axis);
    }

    private void confirmLate() {
        for (int i = late.size()-1; i >= 0; i--) {
            Point[] group = late.get(i);
            if (group[0].progress(axis) * direction < LEARN) continue;
            boolean linked = group.length == 1, valid = true;
            for (Point p : group) {
                if (p.progress(axis) * direction < LEARN || p.progress(3-Math.abs(axis)) != 0
                        || Math.abs(p.progress(axis) - group[0].progress(axis)) > 1 || at.containsKey(key(p.pos))) {
                    valid = false;
                    break;
                }
                if (p.pulls != null) for (var e : p.pulls.entrySet()) {
                    if (e.getValue() == Integer.MIN_VALUE && Arrays.asList(group).contains(e.getKey())) {
                        linked = true;
                        e.getKey().driver = true;
                    }
                }
            }
            if (!linked || !valid) continue;
            for (Point p : group) {
                lateAt.remove(key(p.pos));
                at.put(key(p.pos), p);
                p.pulls = null;
            }
            int next = Arrays.stream(machines).mapToInt(m -> m.slot).max().orElse(-1) + 1;
            machines = Arrays.copyOf(machines, machines.length + 1);
            machines[machines.length-1] = new Machine(group, next);
            tracks = at.values().toArray(Point[]::new);
            distances = new int[tracks.length];
            late.remove(i);
            suspects.remove(i);
            rowReported = false;
            dirty = true;
        }
    }

    private String health() {
        if (outside) return "监控失效 · " + interruption;
        if (recordMismatch) return "跟踪异常 · 重载后整排记录与实物不符，请核对存档和现场，必要时重新学习";
        String turn = pendingTurns == 0 ? "" : " · " + pendingTurns + " 台可能先行返程，方向待核实";
        if (lostCount > 0) return "跟踪异常 · " + lostCount + " 台活塞缺失或朝向不符，请检查实物或重新学习"
                + (paused == 0 ? "" : " · " + paused + " 台所在区块未运行") + turn;
        if (paused != 0) return (paused == machines.length ? "监控暂停" : "部分监控") + " · "
                + paused + " 台所在区块未运行，无法确认全部到站" + turn;
        if (pendingTurns != 0) {
            for (Machine m : machines) if (m.directionPending)
                return "换向待核实" + turn + "，请检查 [" + m.members[0].pos.toShortString() + "]";
        }
        if (!suspects.isEmpty()) return "学习待核实 · 疑似遗漏 " + suspects.size() + " 台，起点 ["
                + suspects.getFirst().toShortString() + "]，请核对出发情况" + (late.isEmpty() ? "，需重新学习" : "");
        if (stationUnknown) return "停机待核实 · 车站区块或站体证据不足";
        return "监控暂停 · 等待复核";
    }

    private void reportHealth(MinecraftServer server) {
        if (unavailable()) {
            stableSince = 0;
            if (limitedSince == 0) limitedSince = tick;
            String text = health();
            if (tick - limitedSince >= CONFIRM && (!unsafe || lostCount > 0 || paused != 0 || outside
                    || tick - limitedSince >= DOCK_CONFIRM)
                    && !text.equals(notified)
                    && (lastHealth == 0 || tick - lastHealth >= REPORT_INTERVAL)) {
                ACGWorldEaterHelper.announce(server, box.id, text, true);
                lastHealth = tick;
                notified = text;
            }
        } else {
            limitedSince = 0;
            if (notified == null) {
                stableSince = 0;
                return;
            }
            if (stableSince == 0) stableSince = tick;
            if (tick - stableSince >= DOCK_CONFIRM) {
                notified = null;
                ACGWorldEaterHelper.announce(server, box.id, "已恢复对 " + machines.length + " 台排水机的监控。", false);
            }
        }
    }

    private void finishLearning() {
        if (tnt != null && tick < stableAt) {
            failLearning("等待超时，出站队列尚未稳定");
            return;
        }
        if (tnt != null && !movingTnt) {
            waitForLaunch("未确认携带 TNT 的轰炸机");
            return;
        }
        int[] votes = new int[5];
        for (Point p : at.values()) {
            int x = p.progress(1), z = p.progress(2);
            if (Math.abs(x) >= LEARN && z == 0) votes[2+Integer.signum(x)]++;
            if (Math.abs(z) >= LEARN && x == 0) votes[2+2*Integer.signum(z)]++;
        }
        if (!extended && at.values().stream().anyMatch(p -> p.pulls == null
                || p.pulls.values().stream().noneMatch(v -> v == Integer.MIN_VALUE))) {
            extended = true;
            finishAt = tnt == null ? tick + GRACE : Math.min(tick + GRACE, learnDeadline());
            return;
        }
        finishAt = 0;
        for (int a=-2; a<=2; a++) if (votes[a+2] > votes[axis+2]) axis = a;
        if (axis == 0) {
            if (tnt != null) waitForLaunch("未确认稳定水平行程");
            return;
        }
        List<Point> manualCandidates = null;
        if (tnt == null) {
            manualCandidates = new ArrayList<>(at.values());
            at.values().removeIf(p -> p.progress(axis)*Integer.signum(axis) < LEARN
                    || p.progress(3-Math.abs(axis)) != 0);
            tracks = at.values().toArray(Point[]::new);
        } else {
            tracks = at.values().stream().filter(this::isFlying).toArray(Point[]::new);
        }
        Arrays.sort(tracks, Comparator.comparingLong(p -> key(p.pos)));
        groupByDriver();
        if (manualCandidates == null) {
            if (!selectSweepers()) return;
        } else if (manualCandidates.size() > tracks.length) {
            var row = new ArrayList<>(Arrays.asList(machines));
            includeShortLaunches(row, manualCandidates);
            if (row.size() > machines.length) acceptRow(row);
        }
        waitingFor = null;
        direction = Integer.signum(axis);
        haveFront = true;
        extreme = legStart = 0;
        distances = new int[at.size()];
        checkCoverage();
        dirty = true;
        String text = "世吞 #" + box.id + " 学习完成，跟踪点=" + at.size() + "，分组=" + machines.length;
        ACGLog.info(text);
        notice("世吞 #" + box.id + " 已跟踪 " + machines.length + " 台排水机，请核对实际数量。"
                + (suspects.isEmpty() ? "" : health()));
    }

    static void update(MinecraftServer server) {
        if (count == 0) return;
        if (!CarpetACGAdditionSettings.worldEater) {
            if (!disabled) for (int i = 0; i < count; i++) {
                DrainMonitor m = active[i];
                m.sampled = false;
                for (Machine machine : m.machines) {
                    machine.behindSince = machine.pendingSince = 0;
                    machine.paused = true;
                }
            }
            disabled = true;
            return;
        }
        disabled = false;
        if (!server.tickRateManager().runsNormally()) return;
        if (++tick % 5 != 0) return;
        for (int i=0; i<count; i++) {
            DrainMonitor m = active[i];
            if (m.overflow) continue;
            if (m.axis != 0) {
                m.check(server);
                m.reportHealth(server);
            }
            else if (m.finishAt != 0 && tick >= m.finishAt) m.finishLearning();
        }
    }

    // Only the main row can turn the monitor around, never a late repair.
    private void observeFront(int front) {
        if (!haveFront) {
            legStart = extreme = front;
            haveFront = true;
        }
        int advance = (front - extreme) * direction;
        if (advance > 0) extreme = front;
        if (advance <= -LAG) {
            if (Math.abs(extreme - legStart) >= LEARN) {
                if (direction > 0) highStop = extreme;
                else lowStop = extreme;
            }
            legStart = extreme;
            extreme = front;
            direction = -direction;
            dirty = true;
            for (Machine machine : machines) {
                machine.behindSince = 0;
                machine.returnFrom = null;
                machine.pendingSince = 0;
                machine.downMoves = 0;
                machine.pushFailed = false;
            }
        }
        if (rowReported && Math.abs(front - stoppedAt) >= LAG) {
            dirty = true;
            rowReported = false;
        }
    }

    // Only reuse a ticking chunk inside this synchronous sample. Never hold a
    // chunk across ticks or ask the server to provide an unloaded neighbour.
    private LevelChunk tickingChunk(BlockPos pos) {
        int x = pos.getX() >> 4, z = pos.getZ() >> 4;
        if (sampledChunk != null && sampledX == x && sampledZ == z) return sampledChunk;
        LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
        if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)) return null;
        sampledX = x;
        sampledZ = z;
        return sampledChunk = chunk;
    }

    // Sample one vote per machine, independent of its piston count. Reuse the tail
    // of distances as scratch space. The prefix contains previous machine votes.
    private boolean sample(Machine machine, int offset, boolean verify) {
        int end = offset;
        Point mismatch = null;
        boolean moving = false;
        int missing = 0;
        machine.minEdge = Integer.MAX_VALUE;
        machine.maxEdge = Integer.MIN_VALUE;
        for (Point p : machine.members) {
            var chunk = tickingChunk(p.pos);
            if (chunk == null) {
                machine.paused = true;
                machine.suspectSince = 0;
                machine.behindSince = machine.pendingSince = 0;
                paused++;
                return false;
            }
            int absolute = Math.abs(axis) == 1 ? p.pos.getX() : p.pos.getZ();
            if (verify || machine.paused || machine.uncertain || machine.suspect != null) {
                var state = chunk.getBlockState(p.pos);
                if (state.is(Blocks.MOVING_PISTON)) moving = true;
                else if (!state.is(Blocks.STICKY_PISTON)) { mismatch = p; missing++; }
                else if (p.facing == null) {
                    p.facing = state.getValue(PistonBaseBlock.FACING);
                    dirty = true;
                } else if (p.facing != state.getValue(PistonBaseBlock.FACING)) { mismatch = p; missing++; }
            }
            machine.minEdge = Math.min(machine.minEdge, absolute);
            machine.maxEdge = Math.max(machine.maxEdge, absolute);
            distances[end++] = p.progress(axis);
        }
        if (verify || machine.paused || machine.uncertain || machine.suspect != null) machine.missing = missing;
        if (mismatch != null) {
            if (machine.suspect != mismatch || machine.suspectSince == 0) machine.suspectSince = tick;
            machine.suspect = mismatch;
            if (tick - machine.suspectSince >= CONFIRM && !machine.lost) {
                machine.lost = dirty = true;
                machine.rearm();
                stalled.remove(machine);
                rowReported = false;
            }
        } else if (!moving && machine.suspect != null) {
            machine.suspect = null;
            if (machine.lost) {
                machine.lost = false;
                machine.last = tick;
                dirty = true;
            }
        }
        if (machine.lost) lostCount++;
        machine.uncertain = machine.suspect != null || moving && tick - machine.last >= CONFIRM;
        if (machine.uncertain) unsafe = true;
        if (machine.paused) {
            machine.last = tick;
            machine.paused = false;
        }
        Arrays.sort(distances, offset, end);
        machine.progress = distances[offset + machine.members.length / 2];
        if (machine.uncertain) return false;
        if (machine.fault != null && !machine.lost && !outside && machine.suspect == null) {
            // Compare each base to itself: a stalled machine can be halfway
            // through its cycle. A local shove must not cast multiple votes.
            int forward = 0, backward = 0;
            for (int i = 0; i < machine.members.length; i++) {
                int before = machine.faultPositions == null ? machine.fault.progress : machine.faultPositions[i];
                int current = machine.members[i].progress(axis);
                if (current > before) forward++;
                if (current < before) backward++;
            }
            if (Math.max(forward, backward) > machine.members.length / 2) {
                machine.reversed = (forward > backward ? 1 : -1) * machine.destination < 0;
                stalled.remove(machine);
                machine.rearm();
                if (machine.failedAt < machine.last) machine.pushFailed = false;
            } else if (machine.faultPositions == null) {
                machine.rememberPositions(axis);
            }
        }
        distances[offset] = machine.progress;
        return true;
    }

    // Only read already ticking chunks, and only when issuing a warning.
    private Point reference(Machine machine) {
        if (machine.lost && machine.suspect != null) return machine.suspect;
        Point best = machine.members[0];
        int score = -1;
        for (Point p : machine.members) {
            if (!level.getBlockState(p.pos).is(Blocks.STICKY_PISTON)) continue;
            int priority = p.blocked ? 2 : p.driver ? 1 : 0;
            if (priority > score) {
                score = priority;
                best = p;
            }
        }
        return best;
    }

    private Point legacyReference(List<Machine> group) {
        // Use an actual base near the middle height, never a synthetic coordinate.
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        Point best = group.getFirst().members[0];
        for (Machine m : group) {
            int y = m.members[0].pos.getY();
            low = Math.min(low, y);
            high = Math.max(high, y);
        }
        int distance = Integer.MAX_VALUE;
        for (Machine m : group) {
            Point p = m.members[0];
            int d = Math.abs(2 * p.pos.getY() - low - high);
            if (d < distance && level.getBlockState(p.pos).is(Blocks.STICKY_PISTON)) {
                best = p;
                distance = d;
            }
        }
        return best;
    }

    // Close the last two blocks of the normal travelling tolerance only after
    // most machines have settled. A mid-flight Learn can give aligned machines
    // different origins, so require agreement on physical position as well.
    private boolean dockVoter(Machine m) {
        return !m.paused && !m.uncertain && !m.directionPending && tick - m.last >= DOCK_CONFIRM;
    }

    // A return is not a lag. Require an observed retreat from the row's
    // extreme; proximity alone cannot distinguish a genuine short stop.
    private boolean possibleTurn(Machine m, int front, Integer terminal) {
        if (m.paused || m.uncertain || m.returnFrom == null || m.destination != 0) return false;
        if ((m.progress - m.returnFrom) * direction >= 0) {
            m.returnFrom = null;
            dirty = true;
            return false;
        }
        if ((front - m.progress) * direction <= 0 || (front - legStart) * direction < LEARN) return false;
        int end = terminal == null ? front : terminal;
        return Math.abs(front - end) <= 1 && Math.abs(m.returnFrom - end) <= 1;
    }

    private boolean inspectDock(int front, boolean incomplete, boolean comparable, Integer terminal) {
        int settled = 0, down = 0, edge = 0, votes = 0;
        for (Machine m : machines) {
            m.shortfall = 0;
            m.missedDrop = incomplete && m.pushFailed && tick - m.failedAt >= DOCK_CONFIRM;
            if (!comparable || !dockVoter(m) || Math.abs(front - m.progress) >= LAG) continue;
            // Missing votes cannot manufacture a station. Require an exact
            // majority of the original roster at a previously verified end.
            if (incomplete && (terminal == null || front != terminal || m.progress != front
                    || !(direction > 0 ? highVerified : lowVerified))) continue;
            settled++;
            if (m.downMoves >= m.members.length) down++;
            // Majority vote, verified below. No second sort or block lookups.
            int leading = m.leadingEdge(direction);
            if (votes == 0) edge = leading;
            votes += leading == edge ? 1 : -1;
        }
        majorityDocked = settled > machines.length / 2;
        if (!majorityDocked) return false;
        int aligned = 0;
        for (Machine m : machines) {
            if (dockVoter(m) && (incomplete ? m.progress == front : Math.abs(front - m.progress) < LAG)
                    && m.leadingEdge(direction) == edge) aligned++;
        }
        boolean issue = false;
        for (Machine m : machines) {
            if (!dockVoter(m)) continue;
            int gap = (front - m.progress) * direction;
            if (Math.abs(gap) >= LAG) continue;
            int distance = edge - m.leadingEdge(direction);
            Integer prior = direction > 0 ? m.highDock : m.lowDock;
            if (aligned > machines.length / 2 && gap > 0 && distance > 0 && distance < LAG
                    && (terminal == null || front != terminal || prior == null || (prior - m.progress) * direction > 0))
                m.shortfall = distance;
            // A failed station piston can block a neighbour that never gets
            // powered. Compare completed drops even when no return has begun.
            m.missedDrop = (m.pushFailed && tick - m.failedAt >= DOCK_CONFIRM)
                    || (!incomplete && down > machines.length / 2 && m.downMoves < m.members.length);
            if (m.shortfall != 0 || m.missedDrop) issue = true;
        }
        return issue;
    }

    private boolean downwardPiston(BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)) {
            skippedProbe = true;
            return false;
        }
        var state = chunk.getBlockState(pos);
        return state.is(Blocks.PISTON) && state.getValue(PistonBaseBlock.FACING) == Direction.DOWN;
    }

    // The wall is at the nose of the sweeper, not above it. Require both
    // parallel bases facing along the track and a continuous anvil column.
    // The wall-free variant has a distinct pair of offset station pushers.
    private boolean trenchlessEnd(Machine m, Direction travel, boolean aligned) {
        Point base = sweeperBase(m);
        if (base == null) return false;
        int wall = 0, pushers = 0;
        boolean inline = false;
        for (Point p : m.members) {
            if (p.pos.getY() != base.pos.getY()) continue;
            var state = level.getBlockState(p.pos);
            if (!state.is(Blocks.STICKY_PISTON)) return false;
            Direction facing = state.getValue(PistonBaseBlock.FACING);
            if (facing.getAxis() != travel.getAxis()) return false;
            BlockPos edge = p.pos.relative(travel, facing == travel ? 3 : 1);
            var chunk = level.getChunkSource().getChunkNow(edge.getX() >> 4, edge.getZ() >> 4);
            if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)) skippedProbe = true;
            if (chunk != null && chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)
                    && chunk.getBlockState(edge).is(Blocks.ANVIL)
                    && chunk.getBlockState(edge.below()).is(Blocks.ANVIL)
                    && chunk.getBlockState(edge.above()).is(Blocks.ANVIL)) wall++;
            BlockPos high = p.pos.above(8);
            if (downwardPiston(high)) {
                pushers |= 1;
                // At the opposite end both pushers can share one lane,
                // directly above the base and one block towards its nose.
                if (aligned && facing == travel && downwardPiston(high.relative(travel))) inline = true;
            } else if (downwardPiston(high.relative(travel.getOpposite()))) {
                pushers |= 2;
            }
        }
        return wall == 2 || pushers == 3 || inline;
    }

    // Learning in motion can give aligned sweepers different origins.
    // Compare the two bottom bases, excluding the optional upper drive.
    private boolean alignedSweepers() {
        BlockPos first = null;
        for (Machine m : machines) {
            Point base = sweeperBase(m);
            if (base == null) return false;
            if (first == null) first = base.pos;
            for (Point p : m.members) {
                if (p.pos.getY() != base.pos.getY()) continue;
                if (p.pos.getY() != first.getY() || (Math.abs(axis) == 1
                        ? p.pos.getX() != first.getX() : p.pos.getZ() != first.getZ())) return false;
            }
        }
        return true;
    }

    // End modules can have fewer bases, shifting the median by one even
    // when both physical edges coincide. Check both ends of the trip.
    private boolean sameTravelBounds(int front) {
        if (machines.length < 3) return false;
        int startMin = 0, startMax = 0, top = 0;
        for (Machine m : machines) {
            if (m.members.length < 2 || Math.abs(m.progress - front) > 1
                    || m.minEdge != machines[0].minEdge || m.maxEdge != machines[0].maxEdge) return false;
            int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE, y = Integer.MIN_VALUE;
            for (Point p : m.members) {
                int initial = Math.abs(axis) == 1 ? p.x0 : p.z0;
                min = Math.min(min, initial);
                max = Math.max(max, initial);
                y = Math.max(y, p.pos.getY());
            }
            if (m == machines[0]) {
                startMin = min;
                startMax = max;
                top = y;
            } else if (min != startMin || max != startMax || y != top) return false;
        }
        return true;
    }

    // First trip with the return station switched off: there is no reversal
    // yet. Look for the station's overhead pushers once per settled stop.
    private boolean stationAbove(int front) {
        if ((front - legStart) * direction < LEARN) return false;
        Direction along = Math.abs(axis) == 1 ? Direction.EAST : Direction.SOUTH;
        boolean unevenProgress = false;
        for (Machine m : machines) {
            if (m.pushFailed || Math.abs(m.progress - front) >= LAG) return false;
            if (m.progress != front) unevenProgress = true;
        }
        Direction travel = direction > 0 ? along : along.getOpposite();
        boolean aligned = alignedSweepers();
        boolean requireOverhead = unevenProgress && !aligned;
        if (requireOverhead && !sameTravelBounds(front)) return false;
        int votes = 0;
        for (Machine m : machines) {
            boolean found = false;
            for (Point p : m.members) {
                if (!level.getBlockState(p.pos).is(Blocks.STICKY_PISTON)) return false;
                if (found || (unevenProgress && aligned)) continue;
                for (int offset = -1; offset <= 1 && !found; offset++) {
                    BlockPos base = p.pos.relative(along, offset);
                    var chunk = level.getChunkSource().getChunkNow(base.getX() >> 4, base.getZ() >> 4);
                    if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)) {
                        skippedProbe = true;
                        continue;
                    }
                    for (int rise = 1; rise <= 3; rise++) {
                        var state = chunk.getBlockState(base.above(rise));
                        if (state.is(Blocks.PISTON) && state.getValue(PistonBaseBlock.FACING) == Direction.DOWN) {
                            found = true;
                            break;
                        }
                    }
                }
            }
            if (requireOverhead && !found) return false;
            if (found || trenchlessEnd(m, travel, aligned)) votes++;
            else if (unevenProgress) return false;
        }
        return votes > machines.length / 2;
    }

    private boolean completed(Machine m, int gap) {
        if (unavailable() || m.fault != null || m.pushFailed || Math.abs(gap) >= LAG) return false;
        // A failed drop is cleared by completing that drop. A transit repair
        // needs a real stop, or a confirmed turnaround at the same end.
        if (m.destination == direction) {
            if (!majorityDocked || tick - m.last < DOCK_CONFIRM) return false;
            return m.needsDrop ? m.downMoves >= m.members.length : atStation;
        }
        Integer target = m.destination > 0 ? highStop : lowStop;
        return target != null && m.furthest >= m.destination * target - 1;
    }

    private void check(MinecraftServer server) {
        if (outside) return;
        if (regroup) groupByDriver();
        if (!late.isEmpty()) confirmLate();
        int n = 0;
        paused = lostCount = pendingTurns = 0;
        unsafe = false;
        boolean verify = !sampled;
        sampled = true;
        // Spread periodic checks across four slices. A possible stop or repair
        // needs fresh evidence even if a machine's slice is not due yet.
        long lastMove = 0;
        for (Machine machine : machines) {
            lastMove = Math.max(lastMove, machine.last);
            if (machine.destination != 0 && machine.fault == null) verify = true;
        }
        // Recheck all points on the actual publication tick too.
        int timeout = Math.max(1, CarpetACGAdditionSettings.worldEaterStuckSeconds) * 20;
        boolean stopping = !rowReported && tick - lastMove >= DOCK_CONFIRM
                && (!settled || tick - lastMove >= timeout);
        for (Machine machine : machines) {
            boolean due = verify || stopping || machine.destination != 0 || (machine.slot & 3) == (tick / 5 & 3);
            if (sample(machine, n, due)) n++;
        }
        sampledChunk = null;
        if (verifyingReload && paused == 0) {
            boolean allMissing = machines.length > 1;
            for (Machine m : machines) {
                if (m.missing != m.members.length) { allMissing = false; break; }
            }
            if (allMissing != recordMismatch && (allMissing || !unsafe)) {
                recordMismatch = allMissing;
                stalled.replaceAll((machine, alert) -> new ACGWorldEaterHelper.Alert(
                        alert.pos(), alert.reason(), repairDirection(machine)));
            }
            if (!unsafe || !recordMismatch && lostCount > 0) verifyingReload = false;
        }
        boolean incomplete = paused != 0 || unsafe;
        if (partial != incomplete) {
            partial = incomplete;
            partialExtreme = extreme;
            partialTurn = false;
            lastDockProbe = -1;
            splitSince = 0;
            for (Machine m : machines) m.behindSince = m.pendingSince = 0;
        }
        if (n == 0 && lostCount == 0) {
            settled = atStation = false;
            return;
        }
        Arrays.sort(distances, 0, n);
        // Missing values could all lie behind the visible row. Only use the
        // least advanced possible median, and never reverse on partial evidence.
        int rank = direction > 0 ? machines.length / 2 - (machines.length - n) : (machines.length-1) / 2;
        boolean comparable = rank >= 0 && rank < n && (!incomplete || haveFront);
        int front = comparable ? distances[rank] : extreme;
        if (!incomplete) observeFront(front);
        else if (comparable) {
            if ((front - partialExtreme) * direction > 0) partialExtreme = front;
            // A changed sample set can also cause this retreat. Neither case
            // gives reliable evidence of which end the row is heading for.
            if ((front - partialExtreme) * direction <= -LAG) partialTurn = true;
            if (partialTurn) comparable = false;
        }
        // A stopped majority pins the median. Two independent leaders can
        // corroborate a split, but never change the learned direction or end.
        int referenceFront = front;
        if (!incomplete && n >= 5 && (front - legStart) * direction >= LEARN) {
            int lead = distances[direction > 0 ? n - 1 : 0];
            int second = distances[direction > 0 ? n - 2 : 1];
            if (Math.abs(lead - second) <= 1 && (second - front) * direction >= LEARN)
                referenceFront = second;
        }
        Integer terminal = direction > 0 ? highStop : lowStop;
        int stationary = 0;
        long newest = 0;
        for (Machine m : machines) {
            m.directionPending = possibleTurn(m, front, terminal);
            if (m.directionPending && tick - m.last >= CONFIRM) pendingTurns++;
            if (m.paused || m.uncertain) continue;
            int gap = (front - m.progress) * direction;
            if (Math.abs(gap) < LAG && tick - m.last >= CONFIRM) stationary++;
            newest = Math.max(newest, m.last);
        }
        boolean dockFault = inspectDock(referenceFront, incomplete, comparable, terminal);
        atStation = !incomplete && terminal != null && front == terminal;
        settled = !incomplete && pendingTurns == 0 && stationary == n && tick - newest >= DOCK_CONFIRM && !dockFault;
        boolean stopDue = settled && !rowReported && suspects.isEmpty() && tick - newest >= timeout;
        if (settled && !rowReported && suspects.isEmpty() && (terminal == null || Math.abs(front - terminal) <= 1)) {
            if (newest != lastDockProbe || stationUnknown && tick >= nextProbe) {
                lastDockProbe = newest;
                skippedProbe = false;
                stationPushers = stationAbove(front);
                stationUnknown = !stationPushers && (skippedProbe || atStation && (direction > 0 ? highVerified : lowVerified));
                nextProbe = tick + CONFIRM;
                if (stationPushers) {
                    if (direction > 0) highVerified = true;
                    else lowVerified = true;
                    dirty = true;
                }
            }
            if (stationUnknown || stationPushers && tick - newest < TURNAROUND_WAIT) {
                stopDue = false;
            } else if (stopDue && stationPushers && !atStation) {
                if (direction > 0) highStop = front;
                else lowStop = front;
                atStation = dirty = true;
            }
        }
        boolean repaired = false, outstanding = false;
        Machine first = null;
        IdentityHashMap<ServerPlayer, List<ACGWorldEaterHelper.Alert>> reminders = null;
        for (Machine m : machines) {
            if (m.paused || m.uncertain && !m.lost || m.directionPending && !m.missedDrop) {
                m.pendingSince = m.behindSince = 0;
                continue;
            }
            int gap = comparable ? (referenceFront - m.progress) * direction : 0;
            if (m.destination != 0 && !incomplete) m.furthest = Math.max(m.furthest, m.progress * m.destination);
            if (gap < LAG) m.behindSince = 0;
            else if (m.behindSince == 0) m.behindSince = tick;
            boolean lag = m.behindSince != 0 && tick - m.behindSince >= CONFIRM && tick - m.last >= CONFIRM;
            if (!m.lost && !m.missedDrop && m.shortfall == 0 && !lag) {
                m.pendingSince = 0;
                if (m.destination != 0) {
                    if (completed(m, gap)) {
                        stalled.remove(m);
                        m.destination = 0;
                        m.needsDrop = false;
                        repaired = dirty = true;
                    } else outstanding = true;
                }
                continue;
            }
            outstanding = true;
            // Record even queued faults. A second machine may recover before
            // the chat cooldown ends, but still has to finish its leg.
            if (m.destination == 0) {
                m.destination = direction;
                m.furthest = direction * m.progress;
                dirty = true;
            }
            if (m.missedDrop && !m.needsDrop) {
                m.needsDrop = true;
                dirty = true;
            }
            if (!stalled.containsKey(m)) {
                stalled.put(m, describe(m, reference(m), referenceFront, false));
            }
            if (m.fault != null) {
                if (m.reminders != null) {
                    if (reminders == null) reminders = new IdentityHashMap<>();
                    for (ServerPlayer player : m.reminders) {
                        if (server.getPlayerList().getPlayer(player.getUUID()) != player) continue;
                        receipt(player).set(m.slot);
                        reminders.computeIfAbsent(player, ignored -> new ArrayList<>()).add(reminder(m));
                    }
                    m.reminders = null;
                }
                continue;
            }
            if (m.pendingSince == 0) m.pendingSince = tick;
            if (first == null || m.pendingSince < first.pendingSince
                    || (m.pendingSince == first.pendingSince && m.pushFailed && !first.pushFailed)) first = m;
        }
        if (reminders != null) reminders.forEach((player, alerts) ->
                ACGWorldEaterHelper.remind(player, box.id, box.dimension, alerts));
        if (!outstanding && !unavailable() && !receipts.isEmpty()) receipts.clear();
        if (!incomplete && !outstanding && !settled && distances[n-1] - distances[0] >= LAG) {
            if (splitSince == 0) splitSince = tick;
            if (!split && tick - Math.max(newest, splitSince) >= timeout) {
                split = dirty = true;
                ACGWorldEaterHelper.announce(server, box.id, "排水机整排停止移动，位置分散，相差 "
                        + (distances[n-1] - distances[0]) + " 格，无法确认故障组。最近行进方向 " + heading(direction), true);
            }
        } else splitSince = 0;
        if (repaired && !outstanding && !(stopDue && atStation)) {
            ACGWorldEaterHelper.announce(server, box.id, "所有排水机已修复。", false);
        }
        if (first == null) {
            if (stopDue && (!outstanding || !atStation)) {
                if (atStation && stationPushers) {
                    for (Machine m : machines) {
                        m.departureDrop = 0;
                        if (direction > 0) m.highDock = m.progress;
                        else m.lowDock = m.progress;
                    }
                }
                rowReported = true;
                stoppedAt = front;
                dirty = true;
                String message = atStation ? (repaired ? "所有排水机已修复并到站，世吞已停机。" : "所有排水机已到站，世吞已停机。")
                        : "排水机整排停止移动 " + (tick-newest)/20 + " 游戏秒，尚未确认此处是车站。最近行进方向 " + heading(direction);
                ACGWorldEaterHelper.announce(server, box.id, message, !atStation);
            }
            return;
        }
        if (lastReport != 0 && tick - lastReport < REPORT_INTERVAL) return;
        // Pending flags have just been revalidated. Batch only at dispatch,
        // so a moving or unloaded machine never leaves stale coordinates in a queue.
        List<ACGWorldEaterHelper.Alert> alerts = new ArrayList<>();
        BitSet fresh = new BitSet();
        var legacy = new LinkedHashMap<Integer, List<Machine>>();
        for (Machine m : machines) {
            if (m.paused || m.pendingSince == 0 || m.fault != null) continue;
            fresh.set(m.slot);
            if (!m.lost && m.legacyStop() && m.shortfall == 0 && !m.missedDrop) {
                legacy.computeIfAbsent(m.progress, ignored -> new ArrayList<>()).add(m);
            } else {
                var alert = recordFault(m, reference(m), referenceFront, false);
                if (m == first) alerts.addFirst(alert);
                else alerts.add(alert);
            }
        }
        // Old ungrouped saves can have multiple points for the same incident.
        for (List<Machine> group : legacy.values()) {
            Machine leader = group.getFirst();
            var alert = recordFault(leader, legacyReference(group), referenceFront, true);
            for (Machine m : group) {
                m.fault = leader.fault;
                m.pendingSince = 0;
            }
            alerts.add(alert);
        }
        lastReport = tick;
        dirty = true;
        ACGWorldEaterHelper.alert(server, box.id, box.dimension, alerts);
        // A new incident on the same machine invalidates only its old receipt.
        for (BitSet bits : receipts.values()) bits.andNot(fresh);
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            if (!(player instanceof carpet.patches.EntityPlayerMPFake)) receipt(player).or(fresh);
    }

    private String heading(int sign) {
        if (Math.abs(axis) == 1) return sign > 0 ? "向东（+X）" : "向西（-X）";
        return sign > 0 ? "向南（+Z）" : "向北（-Z）";
    }

    private String repairDirection(Machine m) {
        if (recordMismatch) return "待核实，先核对存档与实物";
        if (m.shortfall == 0 && m.missedDrop) return "向下（-Y），检查下压机构及联动范围";
        // The row may have turned around while this machine was still stranded.
        Integer target = m.destination > 0 ? highStop : lowStop;
        boolean reached = target != null && m.furthest >= m.destination * target - 1;
        String heading = heading(reached ? direction : m.destination);
        if (m.departureDrop > 0 && m.departureDrop < m.members.length)
            return heading + "，部分跟踪点未同步下降，请先检查下压及联动机构";
        return heading;
    }

    private ACGWorldEaterHelper.Alert reminder(Machine m) {
        return new ACGWorldEaterHelper.Alert(stalled.get(m).pos(), "", repairDirection(m));
    }

    private ACGWorldEaterHelper.Alert recordFault(Machine m, Point point, int front, boolean backlog) {
        boolean dockIssue = m.shortfall != 0 || m.missedDrop;
        m.fault = new Fault(m.progress, point.pos.getX(), point.pos.getY(), point.pos.getZ(), dockIssue);
        m.rememberPositions(axis);
        m.pendingSince = 0;
        var alert = describe(m, point, front, backlog);
        if (!backlog) stalled.put(m, alert);
        return alert;
    }

    private ACGWorldEaterHelper.Alert describe(Machine m, Point point, int front, boolean backlog) {
        int gap = (front - m.progress) * direction;
        String reason = "持续落后 " + gap + " 格";
        if (m.shortfall != 0) reason = "距同排停靠位置还差 " + m.shortfall + " 格";
        else if (m.missedDrop) reason = m.pushFailed ? "下压受阻" : "未随同排完成下降";
        var state = level.getBlockState(point.pos);
        if (m.lost || !state.is(Blocks.STICKY_PISTON) && !state.is(Blocks.MOVING_PISTON))
            reason = "跟踪点丢失或朝向异常" + (m.lost ? "（" + m.missing + "/" + m.members.length + "）" : "");
        if (backlog) reason += "（旧版未分组，汇总同进度停滞点）";
        return new ACGWorldEaterHelper.Alert(point.pos, reason, repairDirection(m));
    }

    static void reset() {
        Arrays.fill(zones, null);
        Arrays.fill(unavailableZones, null);
        Arrays.fill(active, null);
        disabled = false;
        count = 0;
        tick = 0;
        file = null;
        dirty = false;
    }

    static void load(MinecraftServer server) {
        reset();
        file = server.getWorldPath(LevelResource.ROOT).resolve("carpetacg_drains.json");
        if (Files.notExists(file)) return;
        try {
            if (!Files.isRegularFile(file)) throw new IOException("unreadable monitor file");
            if (Files.size(file) > 32L*1024*1024) throw new IOException("oversized file");
            for (JsonElement raw : JsonParser.parseString(Files.readString(file)).getAsJsonArray()) {
                Saved s = gson.fromJson(raw, Saved.class);
                int id = s.box.id;
                if (id < 1 || id >= zones.length || zones[id] != null || unavailableZones[id] != null)
                    throw new IOException("invalid or duplicate zone ID");
                for (ServerLevel level : server.getAllLevels()) {
                    if (!dimension(level).equals(s.box.dimension)) continue;
                    if (s.axis < -2 || s.axis > 2 || s.points.length > LIMIT
                            || (s.axis != 0 && s.points.length == 0) || learn(level, s.box) != null)
                        throw new IOException("invalid zone");
                    DrainMonitor m = zones[s.box.id];
                    m.axis = s.axis;
                    m.verifyingReload = m.axis != 0;
                    if (s.axis == 0) m.failure = s.failure;
                    if (m.axis != 0 || m.failure != null) m.tnt = null;
                    m.direction = Integer.signum(s.axis);
                    m.interruption = s.interruption;
                    m.outside = s.interruption != null;
                    m.lowVerified = s.lowVerified;
                    m.highVerified = s.highVerified;
                    m.split = s.split;
                    if (s.suspects != null) {
                        if (s.suspects.length > LIMIT) throw new IOException("too many candidates");
                        for (int[] xyz : s.suspects) {
                            if (xyz.length != 3) throw new IOException("invalid candidate");
                            BlockPos pos = new BlockPos(xyz[0], xyz[1], xyz[2]);
                            if (!m.box.contains(pos)) throw new IOException("invalid launch site");
                            m.suspects.add(pos);
                        }
                    }
                    if (s.facings != null && s.facings.length != s.points.length) throw new IOException("invalid facings");
                    m.lowStop = s.lowStop;
                    m.highStop = s.highStop;
                    if (s.extreme != null && s.legStart != null) {
                        m.extreme = s.extreme;
                        m.legStart = s.legStart;
                        m.haveFront = true;
                    }
                    m.distances = new int[s.points.length];
                    m.tracks = new Point[s.points.length];
                    int index = 0;
                    for (int[] v : s.points) {
                        if (v.length != 5) throw new IOException("invalid coordinates");
                        BlockPos pos = new BlockPos(v[2], v[3], v[4]);
                        Point point = new Point(v[0],v[1],pos);
                        if (s.facings != null && s.facings[index] != 0)
                            point.facing = Direction.values()[s.facings[index]-1];
                        m.tracks[index++] = point;
                        if (!m.box.contains(pos) || m.at.put(key(pos), point) != null)
                            throw new IOException("invalid track");
                    }
                    m.restoreMachines(s);
                    break;
                }
                if (zones[id] == null) unavailableZones[id] = raw;
            }
            dirty = false;
        } catch (IOException | RuntimeException e) {
            reset(); // Preserve the original file for recovery.
            ACGLog.error("世吞监控存档读取失败，暂停写入", e);
        }
    }

    private void restoreMachines(Saved s) throws IOException {
        if (s.machines == null) {
            // Old saves have no mechanical evidence. Do not guess by proximity.
            for (Point p : tracks) p.migrationMoves = LEARN + 2;
            groupByDriver();
            return;
        }
        if (s.machines.length > tracks.length) throw new IOException("too many groups");
        machines = new Machine[s.machines.length];
        int offset = 0;
        for (int i = 0; i < machines.length; i++) {
            SavedMachine data = s.machines[i];
            if (data.size < 1 || data.size > tracks.length - offset) throw new IOException("bad group size");
            Machine m = new Machine(Arrays.copyOfRange(tracks, offset, offset + data.size), i);
            for (Point p : m.members) {
                p.parent = m.members[0];
                if (data.legacy) p.migrationMoves = LEARN + 2;
            }
            for (int index : data.drivers) {
                if (index < 0 || index >= data.size) throw new IOException("invalid driver");
                m.members[index].driver = true;
            }
            if (data.fault != null && !box.contains(data.fault.pos())) throw new IOException("invalid alert");
            m.fault = data.fault;
            m.lost = data.lost;
            m.reversed = data.reversed;
            if (data.destination < -1 || data.destination > 1 || data.downMoves < 0)
                throw new IOException("invalid repair state");
            m.returnFrom = data.returnFrom;
            m.lowDock = data.lowDock;
            m.highDock = data.highDock;
            if (m.lost) m.suspect = m.members[0];
            if (data.faultPositions != null && data.faultPositions.length != data.size)
                throw new IOException("invalid fault positions");
            m.faultPositions = data.faultPositions;
            m.destination = data.destination;
            m.furthest = data.furthest;
            m.needsDrop = data.needsDrop;
            if (m.destination == 0 && data.fault != null) {
                m.destination = direction;
                m.furthest = direction * data.fault.progress;
                m.needsDrop = data.pushFailed;
            }
            m.downMoves = data.downMoves;
            m.pushFailed = data.pushFailed;
            m.failedAt = tick;
            if (m.fault != null) {
                stalled.put(m, new ACGWorldEaterHelper.Alert(m.fault.pos(),
                        m.lost ? "跟踪异常，待复核" : "上次确认的故障", repairDirection(m)));
            }
            machines[i] = m;
            offset += data.size;
        }
        if (offset != tracks.length) throw new IOException("incomplete groups");
        if (s.reportedRow != null) {
            rowReported = true;
            stoppedAt = s.reportedRow;
        }
    }

    private Saved snapshot() {
        int[][] rows = new int[axis == 0 ? 0 : tracks.length][];
        int[] facings = new int[rows.length];
        SavedMachine[] groups = new SavedMachine[machines.length];
        int index = 0;
        for (int i = 0; i < machines.length; i++) {
            Machine m = machines[i];
            int[] drivers = new int[m.members.length];
            int count = 0;
            for (int j = 0; j < m.members.length; j++) {
                Point p = m.members[j];
                if (p.driver) drivers[count++] = j;
                if (p.facing != null) facings[index] = p.facing.ordinal() + 1;
                rows[index++] = new int[]{p.x0,p.z0,p.pos.getX(),p.pos.getY(),p.pos.getZ()};
            }
            groups[i] = new SavedMachine(m.members.length, Arrays.copyOf(drivers, count), m.fault,
                    m.members.length == 1 && m.members[0].migrationMoves > 0, m.downMoves, m.pushFailed,
                    m.destination, m.furthest, m.needsDrop, m.faultPositions, m.lost, m.reversed,
                    m.returnFrom, m.lowDock, m.highDock);
        }
        return new Saved(box, Math.abs(axis)*direction, rows, lowStop, highStop, groups,
                rowReported ? stoppedAt : null, failure,
                haveFront ? extreme : null, haveFront ? legStart : null, interruption, facings,
                suspects.isEmpty() ? null : suspects.stream().map(p -> new int[]{p.getX(), p.getY(), p.getZ()})
                        .toArray(int[][]::new), lowVerified, highVerified, split);
    }

    // Snapshot only established tracks. A restart during learning starts a new sample.
    static void save() {
        if (file == null || !dirty) return;
        long started = System.nanoTime();
        List<Object> snapshot = new ArrayList<>(count);
        for (int id = 1; id < zones.length; id++) {
            if (zones[id] != null) snapshot.add(zones[id].snapshot());
            else if (unavailableZones[id] != null) snapshot.add(unavailableZones[id]);
        }
        try {
            byte[] content = gson.toJson(snapshot).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (content.length > 32L * 1024 * 1024)
                throw new IOException("oversized monitor snapshot");
            ACGStoredFile.replaceBytes(file, content);
            dirty = false;
            long elapsed = (System.nanoTime() - started) / 1_000_000;
            if (elapsed >= 50) ACGLog.warn("世吞监控存档耗时 " + elapsed + " ms，活动选区 " + count);
        } catch (IOException e) {
            ACGLog.error("世吞监控存档写入失败", e);
        }
    }
}
