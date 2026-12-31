package com.acg.carpet.util;

import carpet.patches.EntityPlayerMPFake;
import com.acg.carpet.CarpetACGAdditionSettings;
import com.acg.carpet.mixins.DistanceManagerAccessor;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 仅在服务端主线程操作。按实体实例区分同 UUID 的真人和假人。 */
public final class ACGChunkLoadRange
{
    public static final int MAX_RADIUS = 31;
    private static final Map<ServerPlayer, Integer> RADII = new IdentityHashMap<>();

    private ACGChunkLoadRange() {}

    /**
     * 功能是否启用，只看规则 {@code fakePlayerLoad} 的字符串值。
     *
     * <p>规则取值是 true / false / ops / 0～4，这里只区分「整体关闭」和「其余情况」：
     * 只有 {@code false} 算关闭，{@code 0} 是合法权限档（所有人可用），<b>不能当成关闭</b>。
     * 具体某个来源能不能用命令由 {@code CommandHelper.canUseCommand} 判定，不在这一层。</p>
     */
    public static boolean isEnabled()
    {
        return !"false".equals(CarpetACGAdditionSettings.fakePlayerLoad);
    }

    public static Integer getRadius(ServerPlayer player)
    {
        return RADII.get(player);
    }

    public static Map<UUID, Integer> allRadii()
    {
        Map<UUID, Integer> result = new HashMap<>();
        RADII.forEach((player, radius) -> result.put(player.getUUID(), radius));
        return result;
    }

    public static boolean hasDefaultPlayer(Iterable<ServerPlayer> players)
    {
        for (ServerPlayer player : players)
            if (!RADII.containsKey(player)) return true;
        return false;
    }

    public static void setRadius(ServerPlayer player, int radius)
    {
        if (!(player instanceof EntityPlayerMPFake) || radius < 0 || radius > MAX_RADIUS)
            throw new IllegalArgumentException("Invalid fake player or chunk radius");
        change(player, radius);
    }

    public static void clearRadius(ServerPlayer player)
    {
        if (RADII.containsKey(player)) change(player, null);
    }

    private static void change(ServerPlayer player, Integer next)
    {
        if (java.util.Objects.equals(RADII.get(player), next)) return;
        // 按原版上次登记的位置操作。未登记的旁观者仅记录设置，恢复参与时自动生效。
        DistanceManager manager = ((ServerLevel) player.level()).getChunkSource().chunkMap.getDistanceManager();
        SectionPos section = player.getLastSectionPos();
        var players = ((DistanceManagerAccessor) manager).acgGetPlayersPerChunk().get(section.chunk().toLong());
        boolean tracked = players != null && players.contains(player);
        if (tracked) manager.removePlayer(section, player);
        if (next == null) RADII.remove(player);
        else RADII.put(player, next);
        if (tracked) manager.addPlayer(section, player);
    }

    public static void tick(MinecraftServer server)
    {
        if (RADII.isEmpty()) return;
        // 规则被改成 false 时把自定义半径全部清掉，假人恢复跟随原版视距。
        // 0 是合法半径，不算关闭。
        if (!isEnabled())
            List.copyOf(RADII.keySet()).forEach(ACGChunkLoadRange::clearRadius);
        else
            RADII.keySet().removeIf(player -> server.getPlayerList().getPlayer(player.getUUID()) != player);
    }

    public static void forget(ServerPlayer player)
    {
        clearRadius(player);
    }

    public static void clearAll()
    {
        RADII.clear();
    }
}
