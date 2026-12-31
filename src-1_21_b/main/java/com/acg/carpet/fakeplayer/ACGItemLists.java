package com.acg.carpet.fakeplayer;

import com.acg.carpet.util.ACGListEntry;
import com.acg.carpet.util.ACGLog;
import com.acg.carpet.util.ACGStoredFile;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 全局 tradelist 名单（全局唯一一份，不分假人）。
 *
 * 名单条目是「物品 + 可选变体条件」：不带 {@code #} 表示整类，带 {@code #} 表示只匹配某个具体变体。
 * 持久化到世界存档目录的 carpetacg_lists.conf（逗号分隔，与 carpet.conf 同层）。
 * tradeitem 启动后每个 tick 从里查匹配。
 */
public class ACGItemLists
{
    /** 名单记录文件名（世界存档目录） */
    private static final String FILE_NAME = "carpetacg_lists.conf";

    /**
     * 旧版本 {@code seedDefaults()} 预置过的默认名单：附魔之瓶 + 16 色带釉陶瓦，
     * 顺序就是当年写进 conf 的顺序。
     *
     * <p>只迁移内容与旧版生成结果完全相同的文件。</p>
     */
    private static final List<String> LEGACY_SEEDED = List.of(
            "minecraft:experience_bottle",
            "minecraft:white_glazed_terracotta",
            "minecraft:orange_glazed_terracotta",
            "minecraft:magenta_glazed_terracotta",
            "minecraft:light_blue_glazed_terracotta",
            "minecraft:yellow_glazed_terracotta",
            "minecraft:lime_glazed_terracotta",
            "minecraft:pink_glazed_terracotta",
            "minecraft:gray_glazed_terracotta",
            "minecraft:light_gray_glazed_terracotta",
            "minecraft:cyan_glazed_terracotta",
            "minecraft:purple_glazed_terracotta",
            "minecraft:blue_glazed_terracotta",
            "minecraft:brown_glazed_terracotta",
            "minecraft:green_glazed_terracotta",
            "minecraft:red_glazed_terracotta",
            "minecraft:black_glazed_terracotta");

    /** 持续交易名单 */
    private static final Set<ACGListEntry> tradeList = new LinkedHashSet<>();

    private static Path file;
    private static String lastRead;
    private static final List<String> otherLines = new ArrayList<>();
    private static final List<String> unknown = new ArrayList<>();

    private ACGItemLists()
    {
    }

    public static Set<ACGListEntry> getTradeEntries()
    {
        return tradeList;
    }

    /** 这个堆是否命中交易名单（整类或精确变体）。 */
    public static boolean shouldTrade(ItemStack stack)
    {
        return matchesAny(tradeList, stack);
    }

    /** 名单里有没有"整类"这一条（父条目）。 */
    public static boolean hasParent(Set<ACGListEntry> entries, Item item)
    {
        for (ACGListEntry entry : entries)
        {
            if (entry.isParent() && entry.item() == item)
            {
                return true;
            }
        }
        return false;
    }

    /** 名单里有没有这个精确变体。 */
    public static boolean hasVariant(Set<ACGListEntry> entries, Item item, String variant)
    {
        for (ACGListEntry entry : entries)
        {
            if (entry.item() == item && !entry.isParent() && entry.variant().equals(variant))
            {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesAny(Set<ACGListEntry> entries, ItemStack stack)
    {
        if (stack == null || stack.isEmpty())
        {
            return false;
        }
        for (ACGListEntry entry : entries)
        {
            if (entry.matches(stack))
            {
                return true;
            }
        }
        return false;
    }

    public static void unload()
    {
        file = null;
        lastRead = null;
        tradeList.clear();
        otherLines.clear();
        unknown.clear();
    }

    public static void load(MinecraftServer server)
    {
        unload();
        Path path = server.getWorldPath(LevelResource.ROOT).resolve(FILE_NAME);
        try
        {
            if (Files.notExists(path))
            {
                Files.writeString(path, "tradelist=\n", StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE_NEW);
            }
            String content = Files.readString(path, StandardCharsets.UTF_8);
            for (String line : content.lines().toList())
            {
                int eq = line.indexOf('=');
                if (eq <= 0 || !"tradelist".equals(line.substring(0, eq).trim()))
                {
                    otherLines.add(line);
                    continue;
                }
                for (String raw : line.substring(eq + 1).split(","))
                {
                    if (raw.isBlank()) continue;
                    ACGListEntry entry = ACGListEntry.parse(raw);
                    if (entry != null) tradeList.add(entry);
                    else unknown.add(raw);
                }
            }
            file = path;
            lastRead = content;
            // Only migrate the exact list produced by the old default generator.
            if (content.strip().equals("tradelist=" + String.join(",", LEGACY_SEEDED)))
                save(Set.of());
        }
        catch (IOException | SecurityException e)
        {
            unload();
            ACGLog.error("交易名单读取失败，本次暂停写入，原文件已保留", e);
        }
    }

    /** Commit the live list only after publishing the complete file. */
    public static boolean save(Set<ACGListEntry> next)
    {
        if (file == null) return false;
        try
        {
            if (!lastRead.equals(Files.readString(file, StandardCharsets.UTF_8)))
            {
                ACGLog.warn("交易名单文件已被外部修改，暂停覆盖，请重新加载存档");
                return false;
            }
            List<String> keys = new ArrayList<>();
            for (ACGListEntry entry : next) keys.add(entry.key());
            keys.addAll(unknown);
            String content = "tradelist=" + String.join(",", keys) + "\n"
                    + (otherLines.isEmpty() ? "" : String.join("\n", otherLines) + "\n");
            ACGStoredFile.replace(file, content);
            lastRead = content;
            tradeList.clear();
            tradeList.addAll(next);
            return true;
        }
        catch (IOException | SecurityException e)
        {
            ACGLog.error("交易名单写入失败，未应用本次修改", e);
            return false;
        }
    }

    /** 供界面显示的物品 id 全名（不用于落盘）。 */
    public static String itemIdOf(Item item)
    {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }
}
