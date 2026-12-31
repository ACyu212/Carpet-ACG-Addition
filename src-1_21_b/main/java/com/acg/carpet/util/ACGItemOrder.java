package com.acg.carpet.util;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 名单界面的物品排列顺序。
 *
 * <p>直接按物品 id 字典序排，同族物品会被打散：16 色陶瓦与 16 色带釉陶瓦会交错成
 * {@code black_glazed_terracotta / black_terracotta / blue_glazed_terracotta / blue_terracotta ...}，
 * 地毯、羊毛、床、旗帜同样各自散落在全表——看起来乱，找起来也慢。
 *
 * <p>这里把"颜色前缀 + 同族后缀"的物品收进同一个组，组内按颜色顺序（白、橙、品红、淡蓝、黄、绿、粉、
 * 灰、淡灰、青、紫、蓝、棕、绿、红、黑）排列，组与组之间按族名参与整体排序，
 * 于是所有羊毛挨在一起、所有地毯挨在一起、所有陶瓦挨在一起。
 *
 * <p>纯 id 字符串运算，客户端与服务端结果完全一致，可用于决定协议下标。
 */
public final class ACGItemOrder
{
    /** 原版染色顺序 */
    private static final String[] COLORS = {
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"
    };

    /** 有 16 色变体的家族（族名 = 物品路径去掉颜色前缀后的部分） */
    private static final Set<String> FAMILIES = new HashSet<>(Set.of(
            "wool", "carpet", "bed", "banner", "terracotta", "glazed_terracotta",
            "concrete", "concrete_powder", "stained_glass", "stained_glass_pane",
            "shulker_box", "candle", "dye", "wall_banner"
    ));

    private static final Map<String, Integer> COLOR_RANK = new HashMap<>();

    static
    {
        for (int i = 0; i < COLORS.length; i++)
        {
            COLOR_RANK.put(COLORS[i], i);
        }
    }

    /**
     * 组的排序别名：让某个族紧跟在另一个族后面，而不是按字母序被别的族隔开。
     *
     * <ul>
     *   <li>素陶瓦（terracotta）→ 紧跟带釉陶瓦（glazed_terracotta）之后，石匠页两族挨着</li>
     *   <li>羊毛（wool）→ 紧跟地毯（carpet）之后，牧羊人页两族挨着</li>
     * </ul>
     *
     * <p>别名的做法是「原组名 + \\u0001」：以原组名开头的字符串里它最小，
     * 所以紧贴原组之后，且不会再被任何别的组名插进来。纯字符串运算，两侧一致。</p>
     */
    private static final Map<String, String> GROUP_SORT_ALIAS = Map.of(
            "terracotta", "glazed_terracotta\u0001",
            "wool", "carpet\u0001"
    );

    /** 组名参与整体排序时用的键（见 {@link #GROUP_SORT_ALIAS}）。 */
    private static String groupKey(String group)
    {
        return GROUP_SORT_ALIAS.getOrDefault(group, group);
    }

    /** 全局排序：组名 → 颜色序 → 物品 id */
    public static final Comparator<Item> COMPARATOR = (a, b) -> {
        String pa = path(a);
        String pb = path(b);
        String ga = group(pa);
        String gb = group(pb);
        int byGroup = groupKey(ga).compareTo(groupKey(gb));
        if (byGroup != 0)
        {
            return byGroup;
        }
        int byColor = Integer.compare(colorRank(pa, ga), colorRank(pb, gb));
        if (byColor != 0)
        {
            return byColor;
        }
        return pa.compareTo(pb);
    };

    private ACGItemOrder()
    {
    }

    private static String path(Item item)
    {
        return BuiltInRegistries.ITEM.getKey(item).getPath();
    }

    /** 物品所属组名：染色物品取同族后缀，其它物品各成一组（组名 = 自己的路径） */
    private static String group(String path)
    {
        String family = familyOf(path);
        return family == null ? path : family;
    }

    /** 若 {@code path} 是"颜色_族名"且族名在染色家族表里，返回族名，否则 {@code null} */
    private static String familyOf(String path)
    {
        int underscore = path.indexOf('_');
        if (underscore < 0)
        {
            return null;
        }
        String prefix = path.substring(0, underscore);
        if (!COLOR_RANK.containsKey(prefix))
        {
            // light_blue / light_gray 前缀本身带下划线
            int second = path.indexOf('_', underscore + 1);
            if (second < 0)
            {
                return null;
            }
            prefix = path.substring(0, second);
            if (!COLOR_RANK.containsKey(prefix))
            {
                return null;
            }
            underscore = second;
        }
        String rest = path.substring(underscore + 1);
        return FAMILIES.contains(rest) ? rest : null;
    }

    /** 组内颜色序号；不是染色物品返回 -1（排在自己那组最前） */
    private static int colorRank(String path, String group)
    {
        if (path.equals(group))
        {
            return -1;
        }
        int underscore = path.length() - group.length() - 1;
        if (underscore <= 0)
        {
            return -1;
        }
        Integer rank = COLOR_RANK.get(path.substring(0, underscore));
        return rank == null ? -1 : rank;
    }
}
