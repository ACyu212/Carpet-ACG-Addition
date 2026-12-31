package com.acg.carpet.util;

import com.acg.carpet.fakeplayer.ACGItemNames;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 物品目录：服务端与客户端各算一份，顺序必须完全一致，界面点击才能靠下标对上。
 *
 * 这里只碰 BuiltInRegistries 与资源文件，不碰任何服务端专用类，
 * 所以客户端界面可以安全调用。
 */
public final class ACGItemCatalog
{
    /** 承载数据的格子里的 NBT 键 */
    public static final String TAG_IDS = "acg_ids";
    public static final String TAG_KIND = "acg_kind";
    public static final String TAG_PAGE = "acg_page";
    /** 搜索全集段：服务端下发的"可搜索范围"，tradelist 用它而不是全量物品表 */
    public static final String TAG_CATALOG = "acg_catalog";
    /**
     * 可卖变体段：服务端下发的「物品 → 村民实际能卖的变体」。
     * <p>
     * 总览页展开某个物品时，兜底列表要用它而不是 {@code ACGVariants.variantsOf}
     * （后者返回注册表全量，会列出村民根本不卖的变体）。格式每行一条：
     * {@code 物品id|变体1,变体2,...}
     */
    public static final String TAG_POOL = "acg_pool";

    /** 页段：0..26 是当前页内容 */
    public static final int PAGE_SLOT_START = 0;
    public static final int PAGE_SLOT_COUNT = 27;
    /** 名单段：27..53 是名单本身 */
    public static final int MEMBER_SLOT_START = 27;
    public static final int MEMBER_SLOT_COUNT = 27;
    /**
     * 界面自己的载体段总格数：0..53。
     * <p>
     * 读取一律只看这个范围。54 之后是玩家背包格，服务端从不往那里写数据，
     * 玩家自己塞一张带同名附加数据的纸就能改写搜索全集与展开列表 ——
     * 虽然只影响自己的界面，但没有理由认玩家背包里的数据。
     */
    public static final int CARRIER_SLOT_COUNT = MEMBER_SLOT_START + MEMBER_SLOT_COUNT;

    /** 总览页的页号 */
    public static final int PAGE_OVERVIEW = -1;
    /** 名单段格子里 acg_page 写这个值，客户端据此把两段区分开 */
    public static final int MEMBER_MARK = -2;

    /**
     * 变体 payload 的基址。
     * <p>
     * 必须满足 {@code VARIANT_BASE + 物品总数 * VARIANT_STRIDE < PAGE_BASE}，
     * 否则排在后面的物品（药水、喷溅药水、迷之炖菜、药箭都在注册表尾部）算出来的变体号
     * 会越过 {@link #PAGE_BASE}，被 {@link #decodePage} 当成翻页指令吞掉 ——
     * 表现就是这几个物品的变体点不动。1.21.11 注册表 2714 个物品，
     * 当前上限是 {@code (8_000_000 - 1_000_000) / 512 = 13671}，留有足够余量。
     */
    public static final int VARIANT_BASE = 1_000_000;
    /** 每个物品最多能有多少个变体（附魔书最多，仍 < 512） */
    public static final int VARIANT_STRIDE = 512;
    /** 翻页 payload 的基址 */
    public static final int PAGE_BASE = 8_000_000;

    /** 把变体 payload 编码成按钮号 */
    public static int variantPayload(int itemIndex, int variantIndex)
    {
        return VARIANT_BASE + itemIndex * VARIANT_STRIDE + variantIndex;
    }

    /** 解码变体 payload：返回 {-1, -1} 表示这不是变体 payload */
    public static int[] decodeVariant(int payload)
    {
        if (payload < VARIANT_BASE || payload >= PAGE_BASE)
        {
            return new int[]{-1, -1};
        }
        int rest = payload - VARIANT_BASE;
        return new int[]{rest / VARIANT_STRIDE, rest % VARIANT_STRIDE};
    }

    /** 把页号编码成按钮号；{@code professionIndex < 0} 表示总览页 */
    public static int pagePayload(int professionIndex)
    {
        return PAGE_BASE + (professionIndex < 0 ? 0 : professionIndex + 1);
    }

    /** 解码页 payload；返回 {@code Integer.MIN_VALUE} 表示这不是页 payload */
    public static int decodePage(int payload)
    {
        if (payload < PAGE_BASE)
        {
            return Integer.MIN_VALUE;
        }
        int rest = payload - PAGE_BASE;
        return rest == 0 ? PAGE_OVERVIEW : rest - 1;
    }

    private static List<Item> sorted;
    private static Map<Item, Integer> indices;

    private ACGItemCatalog()
    {
    }

    /** 全量物品，按 {@link ACGItemOrder#COMPARATOR} 排：同族物品（羊毛、地毯、陶瓦…）挨在一起。 */
    public static List<Item> sortedAll()
    {
        List<Item> cache = sorted;
        if (cache == null)
        {
            List<Item> list = new ArrayList<>(BuiltInRegistries.ITEM.stream().toList());
            list.sort(ACGItemOrder.COMPARATOR);
            sorted = list;
            cache = list;
        }
        return cache;
    }

    /** 物品在全量列表里的下标，找不到返回 -1。 */
    public static int indexOf(Item item)
    {
        Map<Item, Integer> map = indices;
        if (map == null)
        {
            map = new IdentityHashMap<>();
            List<Item> all = sortedAll();
            for (int i = 0; i < all.size(); i++)
            {
                map.put(all.get(i), i);
            }
            indices = map;
        }
        Integer index = map.get(item);
        return index == null ? -1 : index;
    }

    /** 关键词匹配：同时支持中文名与物品 id。 */
    public static boolean matches(Item item, String query)
    {
        if (query == null || query.isEmpty())
        {
            return true;
        }
        String key = BuiltInRegistries.ITEM.getKey(item).toString().toLowerCase(Locale.ROOT);
        if (key.contains(query))
        {
            return true;
        }
        return ACGItemNames.getOrId(item).toLowerCase(Locale.ROOT).contains(query);
    }

    /** 读格子 NBT 里记录的当前页号（-1 = 总览页）；读不到返回 -1。 */
    public static int readPage(AbstractContainerMenu menu)
    {
        if (menu == null)
        {
            return -1;
        }
        int limit = Math.min(menu.slots.size(), CARRIER_SLOT_COUNT);
        for (int i = 0; i < limit; i++)
        {
            ItemStack stack = menu.slots.get(i).getItem();
            if (stack.isEmpty())
            {
                continue;
            }
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            if (data != null)
            {
                CompoundTag tag = data.copyTag();
                // 跳过"纯全集载体"的格子：它们只带 TAG_CATALOG，不带展示内容
                if (tag.getStringOr(TAG_IDS, "").isEmpty())
                {
                    continue;
                }
                return tag.getIntOr(TAG_PAGE, -1);
            }
        }
        return -1;
    }

    /** 把服务端塞进格子 NBT 的名单条目解析出来（整段 0..CARRIER_SLOT_COUNT-1 都读，不碰玩家背包）。 */
    public static Set<ACGListEntry> readEntries(AbstractContainerMenu menu)
    {
        return readEntries(menu, 0, Integer.MAX_VALUE);
    }

    /** 只读指定格子区间的条目：{@code [startSlot, startSlot + count)}。 */
    public static Set<ACGListEntry> readEntries(AbstractContainerMenu menu, int startSlot, int count)
    {
        Set<ACGListEntry> out = new LinkedHashSet<>();
        if (menu == null)
        {
            return out;
        }
        int from = Math.max(0, startSlot);
        // 只扫界面自己的载体段：玩家背包格（>= CARRIER_SLOT_COUNT）里的同名附加数据一律不认
        int limit = Math.min(menu.slots.size(), CARRIER_SLOT_COUNT);
        int to = count == Integer.MAX_VALUE ? limit : Math.min(limit, from + count);
        for (int i = from; i < to; i++)
        {
            ItemStack stack = menu.slots.get(i).getItem();
            if (stack.isEmpty())
            {
                continue;
            }
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            if (data == null)
            {
                continue;
            }
            CompoundTag tag = data.copyTag();
            String joined = tag.getStringOr(TAG_IDS, "");
            if (joined.isEmpty())
            {
                continue;
            }
            for (String raw : joined.split("\n"))
            {
                ACGListEntry entry = ACGListEntry.parse(raw);
                if (entry != null)
                {
                    out.add(entry);
                }
            }
        }
        return out;
    }

    /**
     * 读服务端下发的「搜索全集」：这些才是这个界面里可以搜索/添加的物品范围。
     *
     * <p>tradelist 的全集是「所有村民能卖的东西」的总和（{@code ACGTradeableItems}），
     * 而不是全量物品注册表 —— 否则能搜到村民根本不卖的物品，点了也加不进去。</p>
     *
     * @return 全集物品；服务端没下发时返回空集合
     */
    public static Set<Item> readCatalog(AbstractContainerMenu menu)
    {
        Set<Item> out = new LinkedHashSet<>();
        if (menu == null)
        {
            return out;
        }
        int limit = Math.min(menu.slots.size(), CARRIER_SLOT_COUNT);
        for (int i = 0; i < limit; i++)
        {
            ItemStack stack = menu.slots.get(i).getItem();
            if (stack.isEmpty())
            {
                continue;
            }
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            if (data == null)
            {
                continue;
            }
            CompoundTag tag = data.copyTag();
            String joined = tag.getStringOr(TAG_CATALOG, "");
            if (joined.isEmpty())
            {
                continue;
            }
            for (String raw : joined.split("\n"))
            {
                net.minecraft.resources.Identifier id = net.minecraft.resources.Identifier.tryParse(raw.trim());
                if (id == null)
                {
                    continue;
                }
                Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
                if (item != null)
                {
                    out.add(item);
                }
            }
        }
        return out;
    }

    /**
     * 读服务端下发的「可卖变体表」：物品 id → 村民实际能卖的变体 key。
     *
     * <p>总览页展开物品时的兜底列表用它。表里没有的物品说明村民不卖，
     * 不该列出任何变体 —— 这正是要修的问题：以前用 {@code variantsOf} 会列出
     * 附魔书 128 本（实际 119）、炖菜 10 种（实际 6）、药水 46 种（实际 41）。</p>
     *
     * @return 物品 id → 变体列表；<b>服务端没下发时返回 {@code null}</b>（区别于"下发了但没有该物品"的空表）；
     *         调用方拿到 {@code null} 时应当留空并给出提示，<b>不要退回全量变体</b>。
     */
    public static Map<String, List<String>> readPool(AbstractContainerMenu menu)
    {
        if (menu == null)
        {
            return null;
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        boolean seenCarrier = false;
        int limit = Math.min(menu.slots.size(), CARRIER_SLOT_COUNT);
        for (int i = 0; i < limit; i++)
        {
            ItemStack stack = menu.slots.get(i).getItem();
            if (stack.isEmpty())
            {
                continue;
            }
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            if (data == null)
            {
                continue;
            }
            CompoundTag tag = data.copyTag();
            // 看键在不在，而不是看值空不空：服务端要表达"明确没有"时会写一个空串载体，
            // 那种情况必须算"读到过"，否则又退回全量变体
            if (!tag.contains(TAG_POOL))
            {
                continue;
            }
            seenCarrier = true;
            String joined = tag.getStringOr(TAG_POOL, "");
            if (joined.isEmpty())
            {
                continue;
            }
            for (String raw : joined.split("\n"))
            {
                int bar = raw.indexOf('|');
                if (bar <= 0)
                {
                    continue;
                }
                String itemId = raw.substring(0, bar).trim();
                if (itemId.isEmpty())
                {
                    continue;
                }
                List<String> variants = new ArrayList<>();
                String rest = raw.substring(bar + 1);
                if (!rest.isEmpty())
                {
                    for (String each : rest.split(","))
                    {
                        String trimmed = each.trim();
                        if (!trimmed.isEmpty())
                        {
                            variants.add(trimmed);
                        }
                    }
                }
                out.put(itemId, variants);
            }
        }
        // 一个载体都没读到 = 服务端还没下发（或下发失败），返回 null，由调用方给出提示；
        // 读到过载体但内容为空 = 服务端明确表示"没有可卖变体"，返回空表 —— 调用方不得退回全量变体
        return seenCarrier ? out : null;
    }
}
