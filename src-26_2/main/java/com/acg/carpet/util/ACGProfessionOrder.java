package com.acg.carpet.util;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * tradelist 职业页的展示顺序。
 *
 * <p>原版村民的出售物按「等级解锁」散落在表里，界面上排出来是乱的：
 * 钻石头和铁锹可能隔着一整个钟。这里给每个职业手工定一份顺序，
 * 同一套装备挨在一起，绿宝石（货币，不是你要换的东西）永远排最后。</p>
 *
 * <p>只影响职业页。总览页显示的是名单本身，
 * 都不走这套顺序（见 {@link ACGItemOrder}）。</p>
 *
 * <p>纯 id 字符串运算，客户端与服务端结果完全一致。</p>
 */
public final class ACGProfessionOrder
{
    /** 原版 16 色顺序，与背包里染色物品的排列一致 */
    private static final String[] COLORS = {
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"
    };

    /** 绿宝石：任何职业页都排最后 */
    private static final String EMERALD = "emerald";

    /** 职业 path → 物品 path 的展示顺序 */
    private static final Map<String, List<String>> ORDER = new HashMap<>();

    /** 每个职业的物品优先级表（物品 path → 名次），预先算好避免每次比较都查 List */
    private static final Map<String, Map<String, Integer>> RANK = new HashMap<>();

    static
    {
        // 盔甲匠：铁套装 → 锁链套装 → 钻石套装 → 盾牌 → 钟 → 绿宝石
        register("armorer",
                "iron_helmet", "iron_chestplate", "iron_leggings", "iron_boots",
                "chainmail_helmet", "chainmail_chestplate", "chainmail_leggings", "chainmail_boots",
                "diamond_helmet", "diamond_chestplate", "diamond_leggings", "diamond_boots",
                "shield", "bell");

        // 皮匠：皮革套装 → 鞍 → 皮革马铠 → 绿宝石
        register("leatherworker",
                "leather_helmet", "leather_chestplate", "leather_leggings", "leather_boots",
                "saddle", "leather_horse_armor");

        // 石匠：陶瓦（先 16 带釉、再 16 普通）→ 石英 → 三种磨制 → 雕纹石砖 → 滴水石块 → 红砖
        List<String> mason = new ArrayList<>();
        for (String color : COLORS)
        {
            mason.add(color + "_glazed_terracotta");
        }
        for (String color : COLORS)
        {
            mason.add(color + "_terracotta");
        }
        mason.add("quartz_block");
        mason.add("quartz_pillar");
        mason.add("polished_andesite");
        mason.add("polished_diorite");
        mason.add("polished_granite");
        mason.add("chiseled_stone_bricks");
        mason.add("dripstone_block");
        mason.add("brick");
        register("mason", mason.toArray(new String[0]));

        // 工具匠：石系列 → 铁系列 → 钻石系列 → 钟 → 绿宝石
        register("toolsmith",
                "stone_axe", "stone_shovel", "stone_pickaxe", "stone_hoe",
                "iron_axe", "iron_shovel", "iron_pickaxe",
                "diamond_axe", "diamond_shovel", "diamond_pickaxe", "diamond_hoe",
                "bell");

        // 武器匠：铁系列 → 钻石系列 → 钟 → 绿宝石
        register("weaponsmith",
                "iron_axe", "iron_sword",
                "diamond_axe", "diamond_sword",
                "bell");
    }

    private ACGProfessionOrder()
    {
    }

    /** 登记一个职业的顺序：给定物品按顺序排，绿宝石固定排最后。 */
    private static void register(String professionPath, String... itemPaths)
    {
        List<String> list = new ArrayList<>(List.of(itemPaths));
        list.add(EMERALD); // 绿宝石永远最后
        ORDER.put(professionPath, list);

        Map<String, Integer> rank = new HashMap<>();
        for (int i = 0; i < list.size(); i++)
        {
            rank.put(list.get(i), i);
        }
        RANK.put(professionPath, rank);
    }

    /** 这个职业有没有自定义顺序。 */
    public static boolean hasOrder(String professionPath)
    {
        return professionPath != null && RANK.containsKey(professionPath);
    }

    /**
     * 该职业的条目排序：先按自定义名次，同物品的变体按 key 排。
     *
     * <p>表里没列的物品（正常情况下不会有）统一排在绿宝石之前、已列物品之后，按 id 稳定排序。</p>
     */
    public static List<ACGListEntry> sorted(Collection<ACGListEntry> entries, String professionPath)
    {
        Map<String, Integer> rank = RANK.get(professionPath);
        List<ACGListEntry> out = new ArrayList<>(entries);
        if (rank == null)
        {
            return out;
        }
        Integer emeraldRank = rank.get(EMERALD);
        out.sort(Comparator
                .comparingInt((ACGListEntry e) -> rankOf(e, rank, emeraldRank))
                .thenComparing(ACGProfessionOrder::variantKey)
                .thenComparing(e -> pathOf(e.item())));
        return out;
    }

    /** 物品在该职业里的名次；未列出的物品排在绿宝石之前，绿宝石永远最大。 */
    private static int rankOf(ACGListEntry entry, Map<String, Integer> rank, Integer emeraldRank)
    {
        String path = pathOf(entry.item());
        Integer r = rank.get(path);
        if (r != null)
        {
            return r;
        }
        // 未登记：排在"已登记物品"之后，但仍在绿宝石之前
        return emeraldRank == null ? Integer.MAX_VALUE - 1 : emeraldRank - 1;
    }

    private static String variantKey(ACGListEntry entry)
    {
        return entry.variant() == null ? "" : entry.variant();
    }

    private static String pathOf(Item item)
    {
        return BuiltInRegistries.ITEM.getKey(item).getPath();
    }
}
