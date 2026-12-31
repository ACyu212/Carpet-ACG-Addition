package com.acg.carpet.util;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.npc.villager.VillagerType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 每个职业"实际能换到什么"的条目清单（tradelist 左侧职业按钮用）。
 *
 * 必须用真实村民实例去调 {@code ItemListing.getOffer(ServerLevel, Entity, RandomSource)}：
 * 部分交易先判 {@code instanceof VillagerDataHolder}，传 null 拿不到结果。
 * 结果按 id 字符串去重，顺序稳定（首次出现序）。
 *
 * 只在服务端调用；客户端拿到的内容来自菜单载体 NBT，不需要这份计算。
 */
public final class ACGProfessionOffers
{
    private static final int RANDOM_TRIES = 32;

    private static MinecraftServer cachedServer;
    private static final Map<ResourceKey<VillagerProfession>, List<ACGListEntry>> CACHE = new LinkedHashMap<>();

    @SuppressWarnings("unchecked")
    private static final ResourceKey<VillagerType>[] ALL_VILLAGER_TYPES = new ResourceKey[] {
            VillagerType.DESERT, VillagerType.JUNGLE, VillagerType.PLAINS, VillagerType.SAVANNA,
            VillagerType.SNOW, VillagerType.SWAMP, VillagerType.TAIGA
    };

    public static void unload()
    {
        cachedServer = null;
        CACHE.clear();
    }

    private ACGProfessionOffers()
    {
    }

    /** 该职业能交易出的条目（含精确变体）。 */
    public static List<ACGListEntry> entries(MinecraftServer server, ResourceKey<VillagerProfession> profession)
    {
        if (server == null || profession == null)
        {
            return List.of();
        }
        try
        {
            if (cachedServer != server)
            {
                CACHE.clear();
                cachedServer = server;
            }
            List<ACGListEntry> cached = CACHE.get(profession);
            if (cached != null)
            {
                return cached;
            }
            List<ACGListEntry> built = build(server, profession);
            if (built == null)
            {
                // 构建中途出错：手上只是半份清单，写进缓存就等于把残缺结果永久记住
                // （该职业页此后一直缺条目，刷新也不恢复）。这次先不显示，下次调用重算。
                return List.of();
            }
            CACHE.put(profession, built);
            return built;
        }
        catch (RuntimeException e)
        {
            // 调用方（界面）没有保护，异常冒出去就是点职业按钮直接出错。
            ACGLog.error("profession entries failed: " + profession, e);
            return List.of();
        }
    }

    /**
     * @return 该职业的完整条目清单；中途出错返回 {@code null} 表示"这次没算成"，
     *         调用方不得把它当结果缓存（半份清单缓存起来就是永久残缺）。
     */
    private static List<ACGListEntry> build(MinecraftServer server, ResourceKey<VillagerProfession> profession)
    {
        Set<String> seen = new LinkedHashSet<>();
        List<ACGListEntry> out = new ArrayList<>();
        ServerLevel level = server.overworld();
        if (level == null)
        {
            return null; // 环境未就绪，不算完成，不缓存
        }
        // 物品清单直接来自写死的版本表，不再遍历交易表、不再采样。
        // 采样既撞不全（16 色旗帜只出 8 种），每次跑还可能不一样。
        Set<Item> items = ACGTradeTable.items(profession);
        if (items.isEmpty())
        {
            return out;
        }
        try
        {
            for (Item item : items)
            {
                // 带变体的物品：变体清单也写死在 ACGTradeTable 里，不再展开注册表/配方。
                // 附魔书 116/119、药箭 41/43、炖菜 6，数量与内容都按版本定死。
                if (item == Items.ENCHANTED_BOOK)
                {
                    collectAllEnchantBooks(out, seen);
                    continue;
                }
                if (item == Items.TIPPED_ARROW)
                {
                    collectAllPotions(out, seen);
                    continue;
                }
                if (item == Items.SUSPICIOUS_STEW)
                {
                    collectAllStewEffects(out, seen);
                    continue;
                }
                addEntry(out, seen, new ItemStack(item));
            }
        }
        catch (RuntimeException e)
        {
            ACGLog.error("profession build failed: " + profession, e);
            return null;
        }
        return out;
    }

    /**
     * 附魔书：图书管理员卖的就是带一档附魔的随机书。
     *
     * <p><b>清单写死在 {@link ACGTradeTable#enchantVariants()}，不查标签、不遍历注册表。</b>
     * 原版 {@code EnchantBookForEmeralds} 是 {@code getRandomElementOf(#minecraft:tradeable, random)}，
     * 所以只有那个标签里的附魔可卖。数量按版本定死：</p>
     * <ul>
     *   <li>1.21 - 1.21.10：39 个附魔，max_level 求和 <b>116</b>（没有 {@code lunge}）</li>
     *   <li>1.21.11 起：40 个附魔，max_level 求和 <b>119</b>（{@code lunge} 突进 I/II/III 是新增的）</li>
     * </ul>
     *
     * <p>登记表里 43 个附魔 max_level 求和是 128，被排除的 3 个是
     * {@code soul_speed(3) + swift_sneak(3) + wind_burst(3)} —— 村民永远不卖。</p>
     */
    private static void collectAllEnchantBooks(List<ACGListEntry> out, Set<String> seen)
    {
        for (String variant : ACGTradeTable.enchantVariants())
        {
            addEntry(out, seen, Items.ENCHANTED_BOOK, variant);
        }
    }

    /**
     * 药箭：清单写死在 {@link ACGTradeTable#potionVariants()}，不查酿造配方。
     *
     * <p>口径：注册表里有、效果非空、能酿出来。{@code water / mundane / thick / awkward}
     * 没效果所以排除，{@code luck} 在注册表里但原版从没给过配方也排除。</p>
     *
     * <p>数量按版本定死：1.21 - 26.3 是 <b>41</b> 种；26.4 是 <b>43</b> 种，
     * 多的两种是 {@code freezing}（900 tick）与 {@code long_freezing}（1800 tick）。</p>
     */
    private static void collectAllPotions(List<ACGListEntry> out, Set<String> seen)
    {
        for (String variant : ACGTradeTable.potionVariants())
        {
            addEntry(out, seen, Items.TIPPED_ARROW, variant);
        }
    }

    /**
     * 可疑的炖菜：只有农民卖的那 6 种效果才有意义。
     *
     * <p>不能遍历全部状态效果 —— 原版农民只卖固定几种炖菜，其余效果的炖菜
     * 村民根本给不了，列出来就是错的。而且每种效果在 {@link ACGVariants}
     * 里要有对应的图标与时长数据，凑不出来的会退化成一个通用图标。</p>
     *
     * <p>这 6 种从 1.21 到 26.4 从未变过。</p>
     */
    private static void collectAllStewEffects(List<ACGListEntry> out, Set<String> seen)
    {
        for (String variant : ACGTradeTable.stewVariants())
        {
            addEntry(out, seen, Items.SUSPICIOUS_STEW, variant);
        }
    }


    /** 直接按「物品 + 变体」记一条（药水池这类结果物品固定、变体来自枚举的场景用） */
    private static void addEntry(List<ACGListEntry> out, Set<String> seen, ACGListEntry candidate)
    {
        if (candidate == null)
        {
            return;
        }
        if (seen.add(candidate.key()))
        {
            out.add(candidate);
        }
    }

    private static void addEntry(List<ACGListEntry> out, Set<String> seen, Item item, String variant)
    {
        if (item == null)
        {
            return;
        }
        ACGListEntry candidate = new ACGListEntry(item, variant);
        if (seen.add(candidate.key()))
        {
            out.add(candidate);
        }
    }
    private static void addEntry(List<ACGListEntry> out, Set<String> seen, ItemStack result)
    {
        if (result.isEmpty())
        {
            return;
        }
        ACGListEntry candidate = new ACGListEntry(result.getItem(), ACGVariants.variantOf(result));
        if (seen.add(candidate.key()))
        {
            out.add(candidate);
        }
    }

    /**
     * 图书管理员能卖的附魔书变体。
     *
     * <p>直接来自写死的 {@link ACGTradeTable#enchantVariants()}，与职业页展开同一份数据，
     * 不再查标签、不再需要 level。</p>
     */
    public static List<String> enchantPool(MinecraftServer server)
    {
        return new ArrayList<>(ACGTradeTable.enchantVariants());
    }

    /** 全部药箭变体，直接来自写死的 {@link ACGTradeTable#potionVariants()}。 */
    public static List<String> potionPool(MinecraftServer server)
    {
        return new ArrayList<>(ACGTradeTable.potionVariants());
    }

    /** 全部可疑的炖菜变体，直接来自写死的 {@link ACGTradeTable#stewVariants()}。 */
    public static List<String> stewPool()
    {
        return new ArrayList<>(ACGTradeTable.stewVariants());
    }
}
