package com.acg.carpet.fakeplayer;

import com.acg.carpet.util.ACGProfessionOffers;
import com.acg.carpet.util.ACGTradeTable;
import com.acg.carpet.util.ACGVariants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 村民能作为交易产出交给玩家的物品集合，以及每件物品「村民实际会给的变体」。
 *
 * <p><b>数据全部来自 {@link ACGTradeTable}（按版本写死），不采集、不采样。</b>
 * 早先的实现是遍历交易表、拿真实村民逐条调 {@code getOffer} 采样，问题是：
 * 既撞不全（16 色旗帜只撞出 8 种），每次跑还可能不一样，而且在 26.4 上
 * 一次全量采集要跑上千次 {@code getOffer}，直接把主线程卡住三十多秒。</p>
 *
 * <p>带变体的物品，变体仍按注册表/配方展开（那部分是定值，数量太大写死易漏）：
 * 附魔书按附魔注册表、药箭按酿造配方、可疑的炖菜按状态效果。</p>
 */
public final class ACGTradeableItems
{
    private static MinecraftServer cachedServer;
    private static Set<Item> cached;
    private static Map<Item, List<String>> cachedPool;

    public static void unload()
    {
        cachedServer = null;
        cached = null;
        cachedPool = null;
    }

    private ACGTradeableItems()
    {
    }

    /** 村民交易产出物集合（含绿宝石）。首次调用时构建并缓存。 */
    public static Set<Item> get(MinecraftServer server)
    {
        buildPool(server);
        return cached == null ? Collections.emptySet() : cached;
    }

    /** 该物品是否属于村民交易产出物 */
    public static boolean contains(MinecraftServer server, Item item)
    {
        return get(server).contains(item);
    }

    /** 物品 → 村民实际能卖的变体；没有变体的物品不在表里 */
    public static Map<Item, List<String>> pool(MinecraftServer server)
    {
        buildPool(server);
        return cachedPool == null ? Collections.emptyMap() : cachedPool;
    }

    /**
     * 把变体表编码成下发行：每行 {@code 物品id|变体1,变体2,...}。
     * 客户端 {@code ACGItemCatalog.readPool} 负责解析。
     */
    public static List<String> poolLines(MinecraftServer server)
    {
        List<String> out = new ArrayList<>();
        for (Map.Entry<Item, List<String>> entry : pool(server).entrySet())
        {
            List<String> variants = entry.getValue();
            if (variants == null || variants.isEmpty())
            {
                continue;
            }
            out.add(BuiltInRegistries.ITEM.getKey(entry.getKey()) + "|" + String.join(",", variants));
        }
        return out;
    }

    /**
     * 构建并缓存。物品清单直接取自写死的版本表；只有带变体的几类才去查注册表。
     *
     * <p>缓存按 server 实例失效。这里不再有「每条交易采样 32 次」这种量级的计算，
     * 整体是 13 个职业集合求并集 + 三次注册表遍历，毫秒级。</p>
     */
    private static void buildPool(MinecraftServer server)
    {
        if (server == null)
        {
            cached = Collections.emptySet();
            cachedPool = Collections.emptyMap();
            cachedServer = null;
            return;
        }
        if (cached != null && cachedServer == server)
        {
            return;
        }

        Set<Item> items = new LinkedHashSet<>();
        Map<Item, List<String>> pool = new LinkedHashMap<>();
        try
        {
            for (Item item : ACGTradeTable.all())
            {
                items.add(item);
                if (item == Items.ENCHANTED_BOOK)
                {
                    pool.put(item, ACGProfessionOffers.enchantPool(server));
                }
                else if (item == Items.TIPPED_ARROW)
                {
                    pool.put(item, ACGProfessionOffers.potionPool(server));
                }
                else if (item == Items.SUSPICIOUS_STEW)
                {
                    pool.put(item, ACGProfessionOffers.stewPool());
                }
            }
            cached = items;
            cachedPool = pool;
            cachedServer = server;
        }
        catch (RuntimeException e)
        {
            cached = Collections.emptySet();
            cachedPool = Collections.emptyMap();
            cachedServer = null;
        }
    }

    /** 记一条变体（供变体展开用） */
    static void record(Map<Item, List<String>> pool, Item item, ItemStack stack)
    {
        if (item == null || !ACGVariants.hasVariants(item))
        {
            return;
        }
        String variant = ACGVariants.variantOf(stack);
        if (variant == null || variant.isEmpty())
        {
            return;
        }
        List<String> list = pool.computeIfAbsent(item, key -> new ArrayList<>());
        if (!list.contains(variant))
        {
            list.add(variant);
        }
    }
}
