package com.acg.carpet.util;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 各职业「实际能交易到的物品」清单 —— 全部写死，不采集、不展开注册表。
 *
 * <p><b>为什么写死：</b>村民交易内容在每个 MC 版本都是固定的，同一版本任何存档、
 * 任何群系、任何时间都一样。早先的实现是拿真实村民逐个调 {@code getOffer} 采样，
 * 靠随机撞，结果既可能撞不全（16 色旗帜只撞出 8 种），每次跑还可能不一样，
 * 在 26.4 上一次全量采集要上千次 {@code getOffer}，能把主线程卡住三十多秒。</p>
 *
 * <h2>四张表</h2>
 *
 * <p>版本之间只有两处差异，正交，组合出四档。每档一张完整表，包含该档的
 * 基础物品、附魔书变体、药箭变体、炖菜变体 —— 看一张就知道那个版本能卖什么。</p>
 *
 * <table border="1">
 *   <caption>四张表一览</caption>
 *   <tr><th>表</th><th>MC 版本</th><th>基础物品</th><th>附魔书</th><th>药箭</th><th>炖菜</th></tr>
 *   <tr><td>{@link Tier#MC_1_21_OLD}</td><td>1.21 – 1.21.10</td><td>189</td><td>116</td><td>41</td><td>6</td></tr>
 *   <tr><td>{@link Tier#MC_1_21_11}</td><td>1.21.11</td><td>189</td><td>119</td><td>41</td><td>6</td></tr>
 *   <tr><td>{@link Tier#MC_26_OLD}</td><td>26.1 – 26.3</td><td>190</td><td>119</td><td>41</td><td>6</td></tr>
 *   <tr><td>{@link Tier#MC_26_4}</td><td>26.4</td><td>190</td><td>119</td><td>43</td><td>6</td></tr>
 * </table>
 *
 * <h2>两处差异的来历</h2>
 *
 * <ul>
 *   <li><b>附魔书 116 → 119（表① → 表②）</b>：1.21.11 新增附魔 {@code minecraft:lunge}
 *       （突进，I/II/III），它进了 {@code #minecraft:non_treasure}（35 → 36 项），
 *       而 {@code #minecraft:tradeable} 引用 {@code #non_treasure}，所以图书管理员开始卖它。
 *       1.21 – 1.21.10 没有这个附魔，所以只有 116 种。</li>
 *   <li><b>药箭 41 → 43（表③ → 表④）</b>：26.4 新增药水 {@code minecraft:freezing}
 *       （900 tick = 45 秒）与 {@code minecraft:long_freezing}（1800 tick = 90 秒）。
 *       这一族只有普通版和长时版、没有强效版，所以在药水注册表里占两条，
 *       药箭变体也就多两个。26.1 – 26.3 都没有。</li>
 *   <li><b>基础物品 189 → 190（表①② → 表③④）</b>：26.1 起图书管理员去掉
 *       {@code name_tag}、换成 {@code red_candle} + {@code yellow_candle}。
 *       其余 12 个职业逐项相同。</li>
 * </ul>
 *
 * <h2>写死数据的来源</h2>
 *
 * <p>在对应版本的服务端里遍历交易表/交易标签，把每笔交易的产出物全部导出
 * （{@code DumpTrades} 一次性工具），只去掉藏宝图（用户明确不要，且挂了会跑结构搜索）。
 * 变体清单用 javap 反编译原版类 + 读 jar 内标签/配方导出，两种方法交叉核对。</p>
 *
 * <p><b>绿宝石保留：</b>它是「村民收货币」那条交易的产出面，原版界面上本来就有，
 * 早先误当成货币删掉了。</p>
 *
 * <p><b>空地图 map 保留：</b>它和藏宝图不是一回事，制图师确实卖空白地图。</p>
 *
 * <p><b>写错就炸：</b>静态初始化时任何不存在的物品 id / 附魔 id / 药水 id / 状态效果 id
 * 都会抛 {@link IllegalStateException}，不做静默跳过。清单是定值，写错说明数据本身错了，
 * 应当立刻发现，而不是让玩家拿到一个换不到的东西。</p>
 */
public final class ACGTradeTable
{
    /**
     * 版本档位。每棵源码树在 {@link #tier()} 里指定一个值。
     *
     * <p>副本树将来的对应关系：{@code src-1_21_old / b5 / b / c} → {@code MC_1_21_OLD}；
     * {@code src} → {@code MC_1_21_11}；{@code src-26_1 / 26_2 / 26} → {@code MC_26_OLD}；
     * {@code src-26_4} → {@code MC_26_4}。</p>
     */
    public enum Tier
    {
        /** 1.21 – 1.21.10：无 lunge，药箭 41 */
        MC_1_21_OLD,
        /** 1.21.11：有 lunge，药箭 41 */
        MC_1_21_11,
        /** 26.1 – 26.3：有 lunge，药箭 41 */
        MC_26_OLD,
        /** 26.4：有 lunge，药箭 43（多两种冰冻） */
        MC_26_4
    }

    // ==================================================================
    //  表 ①  MC 1.21 – 1.21.10
    //  基础物品 189、附魔书 116、药箭 41、炖菜 6
    // ==================================================================

    /** 表 ① 的基础物品。图书管理员卖命名牌，没有蜡烛。 */
    private static final String[] BASE_1_21_OLD = {
            "armorer bell chainmail_boots chainmail_chestplate chainmail_helmet chainmail_leggings "
                    + "diamond_boots diamond_chestplate diamond_helmet diamond_leggings emerald "
                    + "iron_boots iron_chestplate iron_helmet iron_leggings shield",
            "butcher cooked_chicken cooked_porkchop emerald rabbit_stew",
            "cartographer black_banner blue_banner brown_banner cyan_banner emerald globe_banner_pattern "
                    + "gray_banner green_banner item_frame light_blue_banner lime_banner magenta_banner map "
                    + "orange_banner pink_banner purple_banner red_banner white_banner yellow_banner",
            "cleric emerald ender_pearl experience_bottle glowstone lapis_lazuli redstone",
            "farmer apple bread cake cookie emerald glistering_melon_slice golden_carrot pumpkin_pie "
                    + "suspicious_stew",
            "fisherman campfire cod_bucket cooked_cod cooked_salmon emerald fishing_rod",
            "fletcher arrow bow crossbow emerald flint tipped_arrow",
            "leatherworker emerald leather_boots leather_chestplate leather_helmet leather_horse_armor "
                    + "leather_leggings saddle",
            "librarian bookshelf clock compass emerald enchanted_book glass lantern name_tag",
            "mason black_glazed_terracotta black_terracotta blue_glazed_terracotta blue_terracotta brick "
                    + "brown_glazed_terracotta brown_terracotta chiseled_stone_bricks cyan_glazed_terracotta "
                    + "cyan_terracotta dripstone_block emerald gray_glazed_terracotta gray_terracotta "
                    + "green_glazed_terracotta green_terracotta light_blue_glazed_terracotta "
                    + "light_blue_terracotta light_gray_glazed_terracotta light_gray_terracotta "
                    + "lime_glazed_terracotta lime_terracotta magenta_glazed_terracotta magenta_terracotta "
                    + "orange_glazed_terracotta orange_terracotta pink_glazed_terracotta pink_terracotta "
                    + "polished_andesite polished_diorite polished_granite purple_glazed_terracotta "
                    + "purple_terracotta quartz_block quartz_pillar red_glazed_terracotta red_terracotta "
                    + "white_glazed_terracotta white_terracotta yellow_glazed_terracotta yellow_terracotta",
            "shepherd black_banner black_bed black_carpet black_wool blue_banner blue_bed blue_carpet "
                    + "blue_wool brown_banner brown_bed brown_carpet brown_wool cyan_banner cyan_bed "
                    + "cyan_carpet cyan_wool emerald gray_banner gray_bed gray_carpet gray_wool green_banner "
                    + "green_bed green_carpet green_wool light_blue_banner light_blue_bed light_blue_carpet "
                    + "light_blue_wool light_gray_banner light_gray_bed light_gray_carpet light_gray_wool "
                    + "lime_banner lime_bed lime_carpet lime_wool magenta_banner magenta_bed magenta_carpet "
                    + "magenta_wool orange_banner orange_bed orange_carpet orange_wool painting pink_banner "
                    + "pink_bed pink_carpet pink_wool purple_banner purple_bed purple_carpet purple_wool "
                    + "red_banner red_bed red_carpet red_wool shears white_banner white_bed white_carpet "
                    + "white_wool yellow_banner yellow_bed yellow_carpet yellow_wool",
            "toolsmith bell diamond_axe diamond_hoe diamond_pickaxe diamond_shovel emerald iron_axe "
                    + "iron_pickaxe iron_shovel stone_axe stone_hoe stone_pickaxe stone_shovel",
            "weaponsmith bell diamond_axe diamond_sword emerald iron_axe iron_sword",
    };

    /** 表 ① 的附魔书：39 个附魔，max_level 求和 116。没有 lunge。 */
    private static final String[] ENCH_1_21_OLD = {
            "aqua_affinity 1", "bane_of_arthropods 5", "binding_curse 1", "blast_protection 4",
            "breach 4", "channeling 1", "density 5", "depth_strider 3", "efficiency 5",
            "feather_falling 4", "fire_aspect 2", "fire_protection 4", "flame 1", "fortune 3",
            "frost_walker 2", "impaling 5", "infinity 1", "knockback 2", "looting 3", "loyalty 3",
            "luck_of_the_sea 3", "lure 3", "mending 1", "multishot 1", "piercing 4", "power 5",
            "projectile_protection 4", "protection 4", "punch 2", "quick_charge 3", "respiration 3",
            "riptide 3", "sharpness 5", "silk_touch 1", "smite 5", "sweeping_edge 3", "thorns 3",
            "unbreaking 3", "vanishing_curse 1",
    };

    /** 表 ① 的药箭：41 种能酿出来的药水。 */
    private static final String[] POTION_1_21_OLD = {
            "fire_resistance", "harming", "healing", "infested", "invisibility", "leaping",
            "long_fire_resistance", "long_invisibility", "long_leaping", "long_night_vision",
            "long_poison", "long_regeneration", "long_slow_falling", "long_slowness",
            "long_strength", "long_swiftness", "long_turtle_master", "long_water_breathing",
            "long_weakness", "night_vision", "oozing", "poison", "regeneration", "slow_falling",
            "slowness", "strength", "strong_harming", "strong_healing", "strong_leaping",
            "strong_poison", "strong_regeneration", "strong_slowness", "strong_strength",
            "strong_swiftness", "strong_turtle_master", "swiftness", "turtle_master",
            "water_breathing", "weakness", "weaving", "wind_charged",
    };

    /** 表 ① 的炖菜：6 种。 */
    private static final String[] STEW_1_21_OLD = {
            "blindness", "jump_boost", "night_vision", "poison", "saturation", "weakness",
    };

    // ==================================================================
    //  表 ②  MC 1.21.11
    //  基础物品 189、附魔书 119、药箭 41、炖菜 6
    // ==================================================================

    /** 表 ② 的基础物品。与表 ① 相同：图书管理员卖命名牌。 */
    private static final String[] BASE_1_21_11 = BASE_1_21_OLD;

    /** 表 ② 的附魔书：40 个附魔，max_level 求和 119。比表 ① 多 lunge（突进 I/II/III）。 */
    private static final String[] ENCH_1_21_11 = {
            "aqua_affinity 1", "bane_of_arthropods 5", "binding_curse 1", "blast_protection 4",
            "breach 4", "channeling 1", "density 5", "depth_strider 3", "efficiency 5",
            "feather_falling 4", "fire_aspect 2", "fire_protection 4", "flame 1", "fortune 3",
            "frost_walker 2", "impaling 5", "infinity 1", "knockback 2", "looting 3", "loyalty 3",
            "luck_of_the_sea 3", "lunge 3", "lure 3", "mending 1", "multishot 1", "piercing 4",
            "power 5", "projectile_protection 4", "protection 4", "punch 2", "quick_charge 3",
            "respiration 3", "riptide 3", "sharpness 5", "silk_touch 1", "smite 5",
            "sweeping_edge 3", "thorns 3", "unbreaking 3", "vanishing_curse 1",
    };

    /** 表 ② 的药箭：与表 ① 相同，41 种。 */
    private static final String[] POTION_1_21_11 = POTION_1_21_OLD;

    /** 表 ② 的炖菜：与表 ① 相同，6 种。 */
    private static final String[] STEW_1_21_11 = STEW_1_21_OLD;

    // ==================================================================
    //  表 ③  MC 26.1 – 26.3
    //  基础物品 190、附魔书 119、药箭 41、炖菜 6
    // ==================================================================

    /** 表 ③ 的基础物品。图书管理员去掉 name_tag，换成 red_candle + yellow_candle。 */
    private static final String[] BASE_26_OLD = {
            "armorer bell chainmail_boots chainmail_chestplate chainmail_helmet chainmail_leggings "
                    + "diamond_boots diamond_chestplate diamond_helmet diamond_leggings emerald "
                    + "iron_boots iron_chestplate iron_helmet iron_leggings shield",
            "butcher cooked_chicken cooked_porkchop emerald rabbit_stew",
            "cartographer black_banner blue_banner brown_banner cyan_banner emerald globe_banner_pattern "
                    + "gray_banner green_banner item_frame light_blue_banner lime_banner magenta_banner map "
                    + "orange_banner pink_banner purple_banner red_banner white_banner yellow_banner",
            "cleric emerald ender_pearl experience_bottle glowstone lapis_lazuli redstone",
            "farmer apple bread cake cookie emerald glistering_melon_slice golden_carrot pumpkin_pie "
                    + "suspicious_stew",
            "fisherman campfire cod_bucket cooked_cod cooked_salmon emerald fishing_rod",
            "fletcher arrow bow crossbow emerald flint tipped_arrow",
            "leatherworker emerald leather_boots leather_chestplate leather_helmet leather_horse_armor "
                    + "leather_leggings saddle",
            "librarian bookshelf clock compass emerald enchanted_book glass lantern red_candle yellow_candle",
            "mason black_glazed_terracotta black_terracotta blue_glazed_terracotta blue_terracotta brick "
                    + "brown_glazed_terracotta brown_terracotta chiseled_stone_bricks cyan_glazed_terracotta "
                    + "cyan_terracotta dripstone_block emerald gray_glazed_terracotta gray_terracotta "
                    + "green_glazed_terracotta green_terracotta light_blue_glazed_terracotta "
                    + "light_blue_terracotta light_gray_glazed_terracotta light_gray_terracotta "
                    + "lime_glazed_terracotta lime_terracotta magenta_glazed_terracotta magenta_terracotta "
                    + "orange_glazed_terracotta orange_terracotta pink_glazed_terracotta pink_terracotta "
                    + "polished_andesite polished_diorite polished_granite purple_glazed_terracotta "
                    + "purple_terracotta quartz_block quartz_pillar red_glazed_terracotta red_terracotta "
                    + "white_glazed_terracotta white_terracotta yellow_glazed_terracotta yellow_terracotta",
            "shepherd black_banner black_bed black_carpet black_wool blue_banner blue_bed blue_carpet "
                    + "blue_wool brown_banner brown_bed brown_carpet brown_wool cyan_banner cyan_bed "
                    + "cyan_carpet cyan_wool emerald gray_banner gray_bed gray_carpet gray_wool green_banner "
                    + "green_bed green_carpet green_wool light_blue_banner light_blue_bed light_blue_carpet "
                    + "light_blue_wool light_gray_banner light_gray_bed light_gray_carpet light_gray_wool "
                    + "lime_banner lime_bed lime_carpet lime_wool magenta_banner magenta_bed magenta_carpet "
                    + "magenta_wool orange_banner orange_bed orange_carpet orange_wool painting pink_banner "
                    + "pink_bed pink_carpet pink_wool purple_banner purple_bed purple_carpet purple_wool "
                    + "red_banner red_bed red_carpet red_wool shears white_banner white_bed white_carpet "
                    + "white_wool yellow_banner yellow_bed yellow_carpet yellow_wool",
            "toolsmith bell diamond_axe diamond_hoe diamond_pickaxe diamond_shovel emerald iron_axe "
                    + "iron_pickaxe iron_shovel stone_axe stone_hoe stone_pickaxe stone_shovel",
            "weaponsmith bell diamond_axe diamond_sword emerald iron_axe iron_sword",
    };

    /** 表 ③ 的附魔书：与表 ② 相同，40 个附魔求和 119。 */
    private static final String[] ENCH_26_OLD = ENCH_1_21_11;

    /** 表 ③ 的药箭：41 种，还没有冰冻药水。 */
    private static final String[] POTION_26_OLD = POTION_1_21_OLD;

    /** 表 ③ 的炖菜：与表 ① 相同，6 种。 */
    private static final String[] STEW_26_OLD = STEW_1_21_OLD;

    // ==================================================================
    //  表 ④  MC 26.4
    //  基础物品 190、附魔书 119、药箭 43、炖菜 6
    // ==================================================================

    /** 表 ④ 的基础物品：与表 ③ 相同，图书管理员卖红黄蜡烛。 */
    private static final String[] BASE_26_4 = BASE_26_OLD;

    /** 表 ④ 的附魔书：与表 ②③ 相同，119。 */
    private static final String[] ENCH_26_4 = ENCH_1_21_11;

    /**
     * 表 ④ 的药箭：43 种。比表 ③ 多 {@code freezing} 与 {@code long_freezing}。
     *
     * <p>26.4 新增药水：{@code freezing} 900 tick（45 秒）、{@code long_freezing}
     * 1800 tick（90 秒）。获取路径是 {@code awkward + ice_ball}（新物品冰球）。
     * 这一族只有普通版和长时版、没有强效版，所以在注册表里占两条。</p>
     */
    private static final String[] POTION_26_4 = {
            "fire_resistance", "freezing", "harming", "healing", "infested", "invisibility",
            "leaping", "long_fire_resistance", "long_freezing", "long_invisibility",
            "long_leaping", "long_night_vision", "long_poison", "long_regeneration",
            "long_slow_falling", "long_slowness", "long_strength", "long_swiftness",
            "long_turtle_master", "long_water_breathing", "long_weakness", "night_vision",
            "oozing", "poison", "regeneration", "slow_falling", "slowness", "strength",
            "strong_harming", "strong_healing", "strong_leaping", "strong_poison",
            "strong_regeneration", "strong_slowness", "strong_strength", "strong_swiftness",
            "strong_turtle_master", "swiftness", "turtle_master", "water_breathing", "weakness",
            "weaving", "wind_charged",
    };

    /** 表 ④ 的炖菜：与表 ① 相同，6 种。 */
    private static final String[] STEW_26_4 = STEW_1_21_OLD;

    // ==================================================================
    //  档位选择
    // ==================================================================

    /**
     * 当前这棵源码树属于哪一档。<b>每棵树只改这一行。</b>
     *
     * <p>{@code src} → {@code MC_1_21_11}；{@code src-26_4} → {@code MC_26_4}。
     * 副本树将来：{@code src-1_21_*} → {@code MC_1_21_OLD}；{@code src-26_1/26_2/26} → {@code MC_26_OLD}。</p>
     */
    private static Tier tier()
    {
        return Tier.MC_1_21_OLD;
    }

    /** 该档的基础物品表 */
    private static String[] baseTable(Tier tier)
    {
        return switch (tier)
        {
            case MC_1_21_OLD -> BASE_1_21_OLD;
            case MC_1_21_11 -> BASE_1_21_11;
            case MC_26_OLD -> BASE_26_OLD;
            case MC_26_4 -> BASE_26_4;
        };
    }

    /** 该档的附魔书清单 */
    private static String[] enchantTable(Tier tier)
    {
        return switch (tier)
        {
            case MC_1_21_OLD -> ENCH_1_21_OLD;
            case MC_1_21_11 -> ENCH_1_21_11;
            case MC_26_OLD -> ENCH_26_OLD;
            case MC_26_4 -> ENCH_26_4;
        };
    }

    /** 该档的药箭清单 */
    private static String[] potionTable(Tier tier)
    {
        return switch (tier)
        {
            case MC_1_21_OLD -> POTION_1_21_OLD;
            case MC_1_21_11 -> POTION_1_21_11;
            case MC_26_OLD -> POTION_26_OLD;
            case MC_26_4 -> POTION_26_4;
        };
    }

    /** 该档的炖菜清单 */
    private static String[] stewTable(Tier tier)
    {
        return switch (tier)
        {
            case MC_1_21_OLD -> STEW_1_21_OLD;
            case MC_1_21_11 -> STEW_1_21_11;
            case MC_26_OLD -> STEW_26_OLD;
            case MC_26_4 -> STEW_26_4;
        };
    }

    // ==================================================================
    //  构造
    // ==================================================================

    /** 职业 id（如 {@code farmer}）→ 该职业能产出的基础物品（不含变体） */
    private static final Map<String, Set<Item>> BY_PROFESSION = new LinkedHashMap<>();

    /** 全部基础物品的并集 */
    private static final Set<Item> ALL = new LinkedHashSet<>();

    /** 附魔书变体，形如 {@code minecraft:sharpness:3} */
    private static final List<String> ENCHANT_VARIANTS;

    /** 药箭变体，形如 {@code minecraft:fire_resistance} */
    private static final List<String> POTION_VARIANTS;

    /** 炖菜变体，形如 {@code minecraft:blindness} */
    private static final List<String> STEW_VARIANTS;

    static
    {
        Tier current = tier();

        // 基础物品
        for (String line : baseTable(current))
        {
            int space = line.indexOf(' ');
            String profession = line.substring(0, space);
            Set<Item> items = new LinkedHashSet<>();
            for (String name : line.substring(space + 1).split(" "))
            {
                if (name.isEmpty())
                {
                    continue;
                }
                items.add(requireItem(name, profession));
            }
            BY_PROFESSION.put(profession, Collections.unmodifiableSet(items));
            ALL.addAll(items);
        }

        // 附魔书：每个附魔按 1..max_level 展开
        List<String> enchants = new ArrayList<>();
        for (String entry : enchantTable(current))
        {
            int space = entry.lastIndexOf(' ');
            String name = entry.substring(0, space);
            int max = Integer.parseInt(entry.substring(space + 1));
            String id = requireEnchantment(name);
            for (int level = 1; level <= max; level++)
            {
                enchants.add(id + ":" + level);
            }
        }
        ENCHANT_VARIANTS = Collections.unmodifiableList(enchants);

        // 药箭
        List<String> potions = new ArrayList<>();
        for (String name : potionTable(current))
        {
            potions.add(requirePotion(name));
        }
        POTION_VARIANTS = Collections.unmodifiableList(potions);

        // 炖菜
        List<String> stews = new ArrayList<>();
        for (String name : stewTable(current))
        {
            stews.add(requireEffect(name));
        }
        STEW_VARIANTS = Collections.unmodifiableList(stews);
    }

    private ACGTradeTable()
    {
    }

    // ==================================================================
    //  查询
    // ==================================================================

    /** 该职业能产出的基础物品；职业不认识时返回空集合 */
    public static Set<Item> items(String professionId)
    {
        Set<Item> items = BY_PROFESSION.get(professionId);
        return items == null ? Set.of() : items;
    }

    /** 按 {@link VillagerProfession} 的 ResourceKey 取，id 从 key 里读 */
    public static Set<Item> items(ResourceKey<VillagerProfession> profession)
    {
        return profession == null ? Set.of() : items(profession.location().getPath());
    }

    /** 全部基础物品的并集（含绿宝石与空地图，不含藏宝图） */
    public static Set<Item> all()
    {
        return ALL;
    }

    /** 附魔书变体（已按 max_level 展开），形如 {@code minecraft:sharpness:3} */
    public static List<String> enchantVariants()
    {
        return ENCHANT_VARIANTS;
    }

    /** 药箭变体，形如 {@code minecraft:fire_resistance}（带命名空间） */
    public static List<String> potionVariants()
    {
        return POTION_VARIANTS;
    }

    /** 炖菜变体，形如 {@code minecraft:blindness}（带命名空间） */
    public static List<String> stewVariants()
    {
        return STEW_VARIANTS;
    }

    // ==================================================================
    //  校验
    // ==================================================================

    /** 取物品；不存在就炸，别静默少了东西 */
    private static Item requireItem(String name, String profession)
    {
        ResourceLocation id = ResourceLocation.withDefaultNamespace(name);
        // Registry.get(id) 在 1.21 / 1.21.1 返回 T 本体，1.21.2 起返回 Optional<Holder.Reference<T>>。
        // getOptional 全版本都返回 Optional<T>，是可移植写法。
        Item held = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (held == null || held == Items.AIR)
        {
            throw new IllegalStateException("ACGTradeTable 里有不存在的物品 id: " + name
                    + "（职业 " + profession + "，档位 " + tier() + "）");
        }
        return held;
    }

    /**
     * 附魔 id 直接拼命名空间，不做注册表校验。
     *
     * <p><b>为什么这里不能校验：</b>1.21 起附魔是<b>数据驱动</b>的（{@code data/minecraft/enchantment/*.json}），
     * 不在 {@code BuiltInRegistries} 里，只有拿到 {@code RegistryAccess}（需要 server 实例）
     * 才能查。而本类的静态初始化在服务端起来之前就要跑完，拿不到那个访问点。</p>
     *
     * <p>代价：附魔名写错时不会在启动阶段炸。但变体串最终要跟
     * {@code ACGVariants.matchesVariant} 里的注册表比对，写错的条目只是永远匹配不上，
     * 不会给玩家一个错误的物品。物品/药水/效果那三类仍然在静态块里强校验。</p>
     */
    private static String requireEnchantment(String name)
    {
        return ResourceLocation.withDefaultNamespace(name).toString();
    }

    /** 校验药水存在，返回带命名空间的 id；不存在就炸 */
    private static String requirePotion(String name)
    {
        ResourceLocation id = ResourceLocation.withDefaultNamespace(name);
        if (BuiltInRegistries.POTION.getOptional(id).isEmpty())
        {
            throw new IllegalStateException("ACGTradeTable 里有不存在的药水 id: " + name
                    + "（档位 " + tier() + "）");
        }
        return id.toString();
    }

    /** 校验状态效果存在，返回带命名空间的 id；不存在就炸 */
    private static String requireEffect(String name)
    {
        ResourceLocation id = ResourceLocation.withDefaultNamespace(name);
        if (BuiltInRegistries.MOB_EFFECT.getOptional(id).isEmpty())
        {
            throw new IllegalStateException("ACGTradeTable 里有不存在的状态效果 id: " + name
                    + "（档位 " + tier() + "）");
        }
        return id.toString();
    }
}
