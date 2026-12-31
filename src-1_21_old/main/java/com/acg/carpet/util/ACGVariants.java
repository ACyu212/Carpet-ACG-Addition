package com.acg.carpet.util;

import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.item.Instrument;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.component.SuspiciousStewEffects;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 变体：一件物品的"具体形态"。
 *
 * 只有六类物品有变体（用户点名范围），其余物品只有"整类"一个概念：
 * <ul>
 *   <li>附魔书 —— 单条附魔 + 等级，key 形如 {@code minecraft:mending:1}</li>
 *   <li>药水 / 喷溅药水 / 滞留药水 / 药箭 —— 药水类型，key 形如 {@code minecraft:swiftness}</li>
 *   <li>烟花火箭 —— 短 / 中 / 长，对应 {@code flightDuration} 1/2/3，key 为 {@code short}/{@code medium}/{@code long}</li>
 *   <li>山羊角 —— 乐器，key 为乐器 id</li>
 *   <li>可疑的炖菜 —— 效果，key 为效果 id</li>
 * </ul>
 *
 * 匹配一律自己读组件：{@link ItemStack#is(Item)} 完全不看组件，原版也没有"包含式"组件比较。
 * 判定只用 {@link Holder#getRegisteredName()} 拿 id 字符串，不需要 RegistryAccess，
 * 所以服务端的掉落/交易动作可以放心调用；只有"列出全部变体""取显示名"才需要 RegistryAccess。
 */
public final class ACGVariants
{
    public static final String FIREWORK_SHORT = "short";
    public static final String FIREWORK_MEDIUM = "medium";
    public static final String FIREWORK_LONG = "long";

    /**
     * 烟花火箭变体对应的飞行<b>档位</b>（{@code flightDuration} 字段的原始值：1 / 2 / 3）。
     * <p>
     * <b>这是档位，不是秒</b>。原版 {@code FireworkRocketEntity} 的实际寿命是
     * {@code 10 * (1 + flightDuration) + 随机 0..12 tick}，一颗 3 档烟花约飞 3.3~3.9 秒，
     * 并不是"3 秒"。原版自己的悬停提示也只写档位（{@code item.minecraft.firework_rocket.flight}
     * 后面跟的就是这个数字），所以这里同样只给档位，不做任何时间换算。
     */
    public static int flightLevel(String variant)
    {
        if (FIREWORK_MEDIUM.equals(variant))
        {
            return 2;
        }
        if (FIREWORK_LONG.equals(variant))
        {
            return 3;
        }
        return 1;
    }

    /**
     * 可疑的炖菜真正能出来的效果 —— <b>只有这 6 种，全是农民会卖的</b>。
     * <p>
     * value 取自交易本身：26.x 是 {@code villager_trade/farmer/4/emerald_suspicious_stew.json}，
     * 1.21.x 是 {@code VillagerTrades.SuspiciousStewForEmerald}，两边数值完全一致。
     * <p>
     * <b>这几个值和合成配方不同，不要按配方抄</b>：跳跃提升交易给 8 秒、配方只有 5 秒；
     * 失明交易 6 秒、配方 11 秒；中毒交易 14 秒、配方 11 秒。按配方抄会让悬停提示显示错时长。
     * <p>
     * <b>抗火、生命恢复、凋零、反胃不在这张表里</b>：它们只出现在
     * {@code recipe/suspicious_stew_from_*.json} 合成配方里，农民永远不卖，
     * 列进来就是把村民买不到的东西写进可卖清单。
     * <p>
     * 顺序按「失明、饱和、跳跃提升、中毒、夜视、虚弱」。
     */
    private static final Map<String, Integer> STEW_EFFECTS = new LinkedHashMap<>();

    static
    {
        STEW_EFFECTS.put("minecraft:blindness", 120);
        STEW_EFFECTS.put("minecraft:saturation", 7);
        STEW_EFFECTS.put("minecraft:jump_boost", 160);
        STEW_EFFECTS.put("minecraft:poison", 280);
        STEW_EFFECTS.put("minecraft:night_vision", 100);
        STEW_EFFECTS.put("minecraft:weakness", 140);
    }

    /**
     * 该效果 id 是不是炖菜真能出的那 6 种之一。
     * <p>
     * <b>当前全仓没有调用点</b>（已用全文检索核实）。保留是因为它是公共 API，
     * 删除要同时改 8 套源码，风险大于收益。
     */
    public static boolean isStewEffect(String effectId)
    {
        return effectId != null && STEW_EFFECTS.containsKey(effectId);
    }

    /**
     * 炖菜的持续 tick；表里没有该效果时退回 160。
     * <p>
     * 表里的数值取的是<b>村民交易</b>，不是合成配方：跳跃提升交易给 8 秒、配方只有 5 秒；
     * 失明交易 6 秒、配方 11 秒；中毒交易 14 秒、配方 11 秒。详见 {@link #STEW_EFFECTS} 的字段注释。
     * <p>
     * 兜底值这里<b>不能</b>写成 {@code SuspiciousStewEffects.DEFAULT_DURATION}：本树同时供
     * 1.21~1.21.4 编译，而该常量只有 1.21.2+ 才有，1.21/1.21.1 引用会编译失败。
     * 160 就是那个常量的值（javap -constants 逐版本核对过），所以行为完全一致。
     */
    public static int stewDuration(String effectId)
    {
        Integer ticks = STEW_EFFECTS.get(effectId);
        return ticks == null ? 160 : ticks;
    }

    /**
     * 每种效果在<b>合成配方</b>里的 tick 数 —— <b>只给 {@link #stackFor} 造图标用</b>。
     * <p>
     * 和 {@link #stewDuration} 分开是因为两件事要的不是同一个数：玩家吃到嘴里的是交易值
     * （{@code stewDuration}，tooltip 显示它），而图标画成哪张图由资源包
     * {@code assets/minecraft/items/suspicious_stew.json} 的 case 决定，那份 case
     * 只写了<b>配方值</b>。塞交易值进去，失明 / 跳跃提升 / 中毒这三张图对不上，退化成通用炖菜图。
     * <p>
     * 六个效果里只有三个和交易值不同，其余三个两边一样：
     * <pre>
     * 效果            配方值(本方法)   交易值(stewDuration)
     * blindness          220              120
     * jump_boost         100              160
     * poison             220              280
     * night_vision       100              100
     * weakness           140              140
     * saturation           7                7
     * </pre>
     * <p>
     * <b>本方法造的 ItemStack 只在客户端渲染用</b>，不会发给玩家、也不进存档
     * （唯一调用点 {@code ACGListScreen.cachedStack} → {@code gg.renderItem}）——
     * 所以这里偏离真实效果值是安全的。若将来有路径把它交给玩家，必须先改回交易值。
     */
    public static int iconDuration(String effectId)
    {
        // 只认这 6 个；表外效果退回 160，与 stewDuration 的兜底保持一致
        if (effectId == null || !STEW_EFFECTS.containsKey(effectId))
        {
            return 160;
        }
        return switch (effectId)
        {
            case "minecraft:blindness" -> 220;
            case "minecraft:jump_boost" -> 100;
            case "minecraft:poison" -> 220;
            default -> STEW_EFFECTS.get(effectId);
        };
    }

    /**
     * 农民实际会卖的炖菜效果 id（按 {@link #STEW_EFFECTS} 的声明顺序）。
     *
     * <p>不能拿全部状态效果去列 —— 原版农民只卖固定这几种，其余效果的炖菜
     * 村民给不了；而且只有这里的条目在 {@link #stewDuration} 里有对应时长，
     * 凑不出来的会退化成同一个通用图标。</p>
     */
    public static java.util.List<String> stewEffectIds()
    {
        return new ArrayList<>(STEW_EFFECTS.keySet());
    }

    private static final String[] ROMAN =
            {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    /** 罗马数字；超过十级用阿拉伯数字（原版附魔最高 5 级，这里只是兜底）。 */
    public static String roman(int level)
    {
        return level >= 1 && level < ROMAN.length ? ROMAN[level] : Integer.toString(level);
    }

    /**
     * 把附魔等级夹取到该附魔的合法范围 {@code [getMinLevel(), getMaxLevel()]}。
     * <p>
     * 变体 key 里的等级是可以被外部造出来的（手改配置、旧数据、损坏的 NBT），
     * 0、负数、超过上限都能出现。不夹取就会造出原版不存在的"锋利 0"、"锋利 99"。
     */
    private static int clampLevel(Enchantment enchantment, int level)
    {
        if (level < enchantment.getMinLevel())
        {
            return enchantment.getMinLevel();
        }
        return Math.min(level, enchantment.getMaxLevel());
    }

    /**
     * 造一个"就是这个变体"的展示用堆栈。
     * <p>
     * 必须带真实组件，否则原版的物品模型拿不到内容：药水/药箭的 tint 读不到
     * {@code POTION_CONTENTS} 就会退回默认深蓝，几十种药水会画成一模一样（1.21-26.3 注册表 46 条、26.4 是 48 条）。
     */
    public static ItemStack stackFor(Item item, String variant, RegistryAccess access)
    {
        if (variant == null || variant.isEmpty())
        {
            return new ItemStack(item);
        }
        try
        {
            if (item == Items.ENCHANTED_BOOK)
            {
                if (access == null)
                {
                    return new ItemStack(item);
                }
                int colon = variant.lastIndexOf(':');
                if (colon <= 0)
                {
                    return new ItemStack(item);
                }
                net.minecraft.resources.ResourceLocation id = net.minecraft.resources.ResourceLocation.tryParse(variant.substring(0, colon));
                int level;
                try
                {
                    level = Integer.parseInt(variant.substring(colon + 1));
                }
                catch (NumberFormatException e)
                {
                    return new ItemStack(item);
                }
                Enchantment enchantment = id == null ? null
                        : access.registryOrThrow(Registries.ENCHANTMENT).getOptional(id).orElse(null);
                if (enchantment == null)
                {
                    return new ItemStack(item);
                }
                // 等级必须夹取到合法范围：0、负数、超过上限的 key 都可能被造出来，
                // 直接塞进组件会得到"附魔书 · 锋利 0"这种原版不存在的东西
                level = clampLevel(enchantment, level);
                Holder<Enchantment> holder = access.registryOrThrow(Registries.ENCHANTMENT).wrapAsHolder(enchantment);
                ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
                mutable.set(holder, level);
                ItemStack stack = new ItemStack(item);
                stack.set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable());
                return stack;
            }
            if (item == Items.POTION || item == Items.SPLASH_POTION
                    || item == Items.LINGERING_POTION || item == Items.TIPPED_ARROW)
            {
                if (access == null)
                {
                    return new ItemStack(item);
                }
                net.minecraft.resources.ResourceLocation id = net.minecraft.resources.ResourceLocation.tryParse(variant);
                if (id == null)
                {
                    return new ItemStack(item);
                }
                Potion potion = access.registryOrThrow(Registries.POTION).getOptional(id).orElse(null);
                if (potion == null)
                {
                    return new ItemStack(item);
                }
                Holder<Potion> holder = access.registryOrThrow(Registries.POTION).wrapAsHolder(potion);
                return PotionContents.createItemStack(item, holder);
            }
            if (item == Items.FIREWORK_ROCKET)
            {
                int flight = FIREWORK_MEDIUM.equals(variant) ? 2 : (FIREWORK_LONG.equals(variant) ? 3 : 1);
                ItemStack stack = new ItemStack(item);
                stack.set(DataComponents.FIREWORKS, new Fireworks(flight, List.of()));
                return stack;
            }
            if (item == Items.GOAT_HORN)
            {
                if (access == null)
                {
                    return new ItemStack(item);
                }
                net.minecraft.resources.ResourceLocation id = net.minecraft.resources.ResourceLocation.tryParse(variant);
                if (id == null)
                {
                    return new ItemStack(item);
                }
                Instrument instrument = access.registryOrThrow(Registries.INSTRUMENT).getOptional(id).orElse(null);
                if (instrument == null)
                {
                    return new ItemStack(item);
                }
                ItemStack stack = new ItemStack(item);
                // 1.21 ~ 1.21.4 的 DataComponents.INSTRUMENT 存的是 Holder<Instrument> 本体，
                // InstrumentComponent 这个包装类是 1.21.5 才有的。
                stack.set(DataComponents.INSTRUMENT,
                        access.registryOrThrow(Registries.INSTRUMENT).wrapAsHolder(instrument));
                return stack;
            }
            if (item == Items.SUSPICIOUS_STEW)
            {
                if (access == null)
                {
                    return new ItemStack(item);
                }
                net.minecraft.resources.ResourceLocation id = net.minecraft.resources.ResourceLocation.tryParse(variant);
                if (id == null)
                {
                    return new ItemStack(item);
                }
                MobEffect effect = access.registryOrThrow(Registries.MOB_EFFECT).getOptional(id).orElse(null);
                if (effect == null)
                {
                    return new ItemStack(item);
                }
                Holder<MobEffect> holder = access.registryOrThrow(Registries.MOB_EFFECT).wrapAsHolder(effect);
                ItemStack stack = new ItemStack(item);
                // 图标用配方值：资源包按「id + duration」精确匹配 case，它只写了配方值的分支。
                // 这里<b>不是</b>真实效果时长 —— 显示用的交易值在 stewDuration/variantInfo 那条路上，
                // 两套值不要合并，详见 iconDuration 的注释。
                stack.set(DataComponents.SUSPICIOUS_STEW_EFFECTS, new SuspiciousStewEffects(
                        List.of(new SuspiciousStewEffects.Entry(holder, iconDuration(variant)))));
                return stack;
            }
        }
        catch (RuntimeException ignored)
        {
            // 注册表缺失等异常一律退回纯物品图标
        }
        return new ItemStack(item);
    }

    private ACGVariants()
    {
    }

    /**
     * 取药水的显示名。{@code path} 是药水 id 的路径部分。
     * <p>
     * 本树同时供 1.21~1.21.4 编译，而取"内部名"的 API 在这条线上是断开的：
     * 1.21 / 1.21.1 只有静态 {@code Potion.getName(Optional<Holder<Potion>>, String)}，
     * 1.21.2+ 才改成实例方法 {@code name()} —— 写死任何一个都会让另一段编译不过。
     * <p>
     * 所以这里不碰 API，只按名字查：
     * <b>先拿路径原样查翻译键，查不到才剥掉 {@code long_}/{@code strong_} 前缀再查。</b>
     * 语言文件里 26 个药水名<b>没有一个</b>以这两个前缀开头（已逐条核对 en_us.json），
     * 因此剥前缀一定落到真实存在的键上；正常药水（如 {@code swiftness}）第一次就命中，
     * 不会被误伤。这样"长效迅捷"能正确显示，而不是蹦出
     * {@code item.minecraft.potion.effect.long_swiftness} 这种原始键名。
     *
     * @param path 药水 id 的路径部分，如 {@code long_swiftness}
     * @return 本地化后的药水名；实在查不到时返回传入的 path 本身
     */
    private static String translatePotion(String path)
    {
        String key = "item.minecraft.potion.effect." + path;
        String name = Component.translatable(key).getString();
        if (!key.equals(name))
        {
            return name;
        }
        // 未命中：翻译器把键原样吐回来了，说明这个键不存在
        if (path.startsWith("long_"))
        {
            String strippedKey = "item.minecraft.potion.effect." + path.substring("long_".length());
            String strippedName = Component.translatable(strippedKey).getString();
            return strippedKey.equals(strippedName) ? name : strippedName;
        }
        if (path.startsWith("strong_"))
        {
            String strippedKey = "item.minecraft.potion.effect." + path.substring("strong_".length());
            String strippedName = Component.translatable(strippedKey).getString();
            return strippedKey.equals(strippedName) ? name : strippedName;
        }
        return name;
    }

    /** 这件物品有没有变体概念。 */
    public static boolean hasVariants(Item item)
    {
        return item == Items.ENCHANTED_BOOK
                || item == Items.POTION
                || item == Items.SPLASH_POTION
                || item == Items.LINGERING_POTION
                || item == Items.TIPPED_ARROW
                || item == Items.FIREWORK_ROCKET
                || item == Items.GOAT_HORN
                || item == Items.SUSPICIOUS_STEW;
    }

    /**
     * 列出该物品在<b>注册表里的全量</b>变体 key。
     * <p>
     * <b>本方法是变体 payload 的下标权威，不是"村民能卖什么"的清单。</b>
     * 服务端 {@code ACGListMenu} 与客户端 {@code ACGListScreen} 都用它的下标定位变体，
     * 两边必须拿到同一个列表，所以这里<b>不能</b>按可交易范围收窄 —— 一旦收窄，
     * 两侧下标会一起错位，变成"点 A 加 B"。要显示"村民实际能卖"请用
     * {@link #variantsOfSellable(Item, RegistryAccess)}。
     * <p>
     * 附魔书、山羊角需要注册表，access 为 null 时返回空列表（界面据此显示"无变体"）。
     */
    public static List<String> variantsOf(Item item, RegistryAccess access)
    {
        List<String> out = new ArrayList<>();
        if (item == Items.ENCHANTED_BOOK)
        {
            if (access == null)
            {
                return out;
            }
            for (Enchantment enchantment : access.registryOrThrow(Registries.ENCHANTMENT).stream().toList())
            {
                String id = access.registryOrThrow(Registries.ENCHANTMENT).getKey(enchantment).toString();
                for (int level = 1; level <= enchantment.getMaxLevel(); level++)
                {
                    out.add(id + ":" + level);
                }
            }
            return out;
        }
        if (item == Items.POTION || item == Items.SPLASH_POTION
                || item == Items.LINGERING_POTION || item == Items.TIPPED_ARROW)
        {
            if (access == null)
            {
                return out;
            }
            for (Potion potion : access.registryOrThrow(Registries.POTION).stream().toList())
            {
                out.add(access.registryOrThrow(Registries.POTION).getKey(potion).toString());
            }
            return out;
        }
        if (item == Items.FIREWORK_ROCKET)
        {
            out.add(FIREWORK_SHORT);
            out.add(FIREWORK_MEDIUM);
            out.add(FIREWORK_LONG);
            return out;
        }
        if (item == Items.GOAT_HORN)
        {
            if (access == null)
            {
                return out;
            }
            for (Instrument instrument : access.registryOrThrow(Registries.INSTRUMENT).stream().toList())
            {
                out.add(access.registryOrThrow(Registries.INSTRUMENT).getKey(instrument).toString());
            }
            return out;
        }
        if (item == Items.SUSPICIOUS_STEW)
        {
            out.addAll(STEW_EFFECTS.keySet());
            return out;
        }
        return out;
    }

    /**
     * 列出该物品<b>村民实际能卖</b>的变体 key —— 界面显示用这个。
     * <p>
     * 与 {@link #variantsOf(Item, RegistryAccess)} 的区别：后者是注册表全量，也是变体 payload 的
     * 下标权威，<b>只能用来定位、不能用来显示</b>（药水全量 46 而村民只卖 41、附魔书全量 128
     * 而村民只卖 119，多出来的那些加进名单永远换不到）。
     * <p>
     * 收窄依据一律是<b>数据包里的可交易标签</b>，不猜、不从注册表反推。能收窄的部分直接收窄；
     * 标签本身不存在的版本（见下）不假装知道，交回全量表由服务端下发表裁决 ——
     * 全空会把该版本的玩家选择整个抹掉，比多列几个糟得多。
     * <p>
     * 各部分的可确定程度不同：
     * <ul>
     *   <li><b>附魔书</b>：8 套全版本都有 {@code EnchantmentTags.TRADEABLE}，本地可直接收窄。
     *       标签在数据集里缺失时返回空表（"没有就是没有"）。</li>
     *   <li><b>药水四兄弟</b>：只有 26.x 有 {@code PotionTags.TRADEABLE}；1.21.x 根本没有药水可交易标签
     *       （村民卖的那 41 种是 {@code VillagerTrades} 里逐条写死的），本地算不出来，
     *       因此退回 {@link #variantsOf} 全量。真正的权威来源始终是服务端采集的可卖表
     *       （{@code ACGTradeableItems.pool} 下发的 {@code acg_pool} 段），界面能用那份就用那份。</li>
     *   <li><b>烟花 / 山羊角 / 炖菜</b>：本来就是固定小集合，原样返回。</li>
     * </ul>
     */
    public static List<String> variantsOfSellable(Item item, RegistryAccess access)
    {
        List<String> all = variantsOf(item, access);
        if (all.isEmpty() || access == null)
        {
            return all;
        }
        if (item == Items.ENCHANTED_BOOK)
        {
            List<String> out = new ArrayList<>();
            for (Enchantment enchantment : access.registryOrThrow(Registries.ENCHANTMENT).stream().toList())
            {
                Holder<Enchantment> holder =
                        access.registryOrThrow(Registries.ENCHANTMENT).wrapAsHolder(enchantment);
                if (!holder.is(EnchantmentTags.TRADEABLE))
                {
                    continue;
                }
                String id = access.registryOrThrow(Registries.ENCHANTMENT).getKey(enchantment).toString();
                // 等级范围必须与 variantsOf 完全一致（1..maxLevel），否则 out 里的 key
                // 在 variantsOf 里 indexOf 不到，界面会把它当"不存在的变体"丢掉
                for (int level = 1; level <= enchantment.getMaxLevel(); level++)
                {
                    out.add(id + ":" + level);
                }
            }
            return out;
        }
        // 药水四兄弟：1.21.x 无药水可交易标签，本地收窄不了，见 Javadoc
        return all;
    }

    /**
     * 读取这个堆栈自己是哪个变体（用于把村民交易结果转成条目）。
     * 无变体、或变体无法确定（如多附魔书）返回 null。
     */
    public static String variantOf(ItemStack stack)
    {
        if (stack == null || stack.isEmpty())
        {
            return null;
        }
        Item item = stack.getItem();
        if (!hasVariants(item))
        {
            return null;
        }
        if (item == Items.ENCHANTED_BOOK)
        {
            ItemEnchantments enchantments =
                    stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
            if (enchantments.size() != 1)
            {
                return null;
            }
            var entry = enchantments.entrySet().iterator().next();
            return entry.getKey().getRegisteredName() + ":" + entry.getIntValue();
        }
        if (item == Items.POTION || item == Items.SPLASH_POTION
                || item == Items.LINGERING_POTION || item == Items.TIPPED_ARROW)
        {
            PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
            if (contents == null || contents.potion().isEmpty())
            {
                return null;
            }
            return contents.potion().get().getRegisteredName();
        }
        if (item == Items.FIREWORK_ROCKET)
        {
            Fireworks fireworks = stack.get(DataComponents.FIREWORKS);
            int flight = fireworks == null ? 1 : fireworks.flightDuration();
            return flight <= 1 ? FIREWORK_SHORT : (flight == 2 ? FIREWORK_MEDIUM : FIREWORK_LONG);
        }
        if (item == Items.GOAT_HORN)
        {
            Holder<Instrument> instrument = stack.get(DataComponents.INSTRUMENT);
            if (instrument == null || instrument.unwrapKey().isEmpty())
            {
                return null;
            }
            return instrument.unwrapKey().get().location().toString();
        }
        if (item == Items.SUSPICIOUS_STEW)
        {
            SuspiciousStewEffects effects = stack.get(DataComponents.SUSPICIOUS_STEW_EFFECTS);
            if (effects == null || effects.effects().isEmpty())
            {
                return null;
            }
            return effects.effects().get(0).effect().getRegisteredName();
        }
        return null;
    }

    /**
     * 药水类的附加说明（效果 + 等级 + 时长），用于悬停提示；其它物品返回空串。
     */
    public static String effectSummary(Item item, String variant, RegistryAccess access)
    {
        if (variant == null || variant.isEmpty() || access == null)
        {
            return "";
        }
        if (item != Items.POTION && item != Items.SPLASH_POTION
                && item != Items.LINGERING_POTION && item != Items.TIPPED_ARROW)
        {
            return "";
        }
        try
        {
            net.minecraft.resources.ResourceLocation id = net.minecraft.resources.ResourceLocation.tryParse(variant);
            if (id == null)
            {
                return "";
            }
            Potion potion = access.registryOrThrow(Registries.POTION).getOptional(id).orElse(null);
            if (potion == null || potion.getEffects().isEmpty())
            {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            for (net.minecraft.world.effect.MobEffectInstance instance : potion.getEffects())
            {
                if (sb.length() > 0)
                {
                    sb.append(" / ");
                }
                sb.append(instance.getEffect().value().getDisplayName().getString());
                if (instance.getAmplifier() > 0 && instance.getAmplifier() < 10)
                {
                    sb.append(' ').append(roman(instance.getAmplifier() + 1));
                }
                // 瞬间生效的效果（治疗、伤害）没有"持续时间"这个概念，原版对它们也不显示时长。
                // 不判这一下就会显示成"0.05 秒"，药箭再乘 1/8 后更是小到没意义。
                if (instance.getEffect().value().isInstantenous())
                {
                    continue;
                }
                // 时长按该物品在原版的 POTION_DURATION_SCALE 缩放（药箭 1/8、滞留药水 1/4），
                // 再统一显示成 分:秒（不足 1 秒保留小数，别被整型除法吃掉）
                sb.append(' ').append(ACGTimeFormat.format(instance.getDuration(), ACGTimeFormat.scaleOf(item)));
            }
            return sb.toString();
        }
        catch (RuntimeException ignored)
        {
            return "";
        }
    }

    /** 这个堆是否命中该变体。 */
    public static boolean matchesVariant(ItemStack stack, Item item, String variant)
    {
        if (variant == null || variant.isEmpty() || stack == null || stack.isEmpty())
        {
            return false;
        }
        if (item == Items.ENCHANTED_BOOK)
        {
            ItemEnchantments enchantments = stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
            // 多附魔书不单独列条目，只能被「附魔书」整类覆盖
            if (enchantments.size() != 1)
            {
                return false;
            }
            var entry = enchantments.entrySet().iterator().next();
            return (entry.getKey().getRegisteredName() + ":" + entry.getIntValue()).equals(variant);
        }
        if (item == Items.POTION || item == Items.SPLASH_POTION
                || item == Items.LINGERING_POTION || item == Items.TIPPED_ARROW)
        {
            PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
            if (contents == null || contents.potion().isEmpty())
            {
                return false;
            }
            return contents.potion().get().getRegisteredName().equals(variant);
        }
        if (item == Items.FIREWORK_ROCKET)
        {
            Fireworks fireworks = stack.get(DataComponents.FIREWORKS);
            int flight = fireworks == null ? 1 : fireworks.flightDuration();
            String key = flight <= 1 ? FIREWORK_SHORT : (flight == 2 ? FIREWORK_MEDIUM : FIREWORK_LONG);
            return key.equals(variant);
        }
        if (item == Items.GOAT_HORN)
        {
            Holder<Instrument> instrument = stack.get(DataComponents.INSTRUMENT);
            if (instrument == null)
            {
                return false;
            }
            return instrument.unwrapKey()
                    .map((ResourceKey<Instrument> key) -> key.location().toString())
                    .map(variant::equals)
                    .orElse(false);
        }
        if (item == Items.SUSPICIOUS_STEW)
        {
            SuspiciousStewEffects effects = stack.get(DataComponents.SUSPICIOUS_STEW_EFFECTS);
            if (effects == null || effects.effects().isEmpty())
            {
                return false;
            }
            return effects.effects().get(0).effect().getRegisteredName().equals(variant);
        }
        return false;
    }

    /**
     * 变体的可读名（中文）。
     * <p>
     * access 为 null 时退回原始 id，保证服务端/客户端都不会因为缺注册表而崩。
     */
    public static Component displayName(Item item, String variant, RegistryAccess access)
    {
        if (variant == null || variant.isEmpty())
        {
            return Component.empty();
        }
        if (item == Items.ENCHANTED_BOOK)
        {
            int colon = variant.lastIndexOf(':');
            if (colon <= 0 || access == null)
            {
                return Component.literal(variant);
            }
            var idPart = net.minecraft.resources.ResourceLocation.tryParse(variant.substring(0, colon));
            int level;
            try
            {
                level = Integer.parseInt(variant.substring(colon + 1));
            }
            catch (NumberFormatException e)
            {
                return Component.literal(variant);
            }
            if (idPart == null)
            {
                return Component.literal(variant);
            }
            Enchantment enchantment = access.registryOrThrow(Registries.ENCHANTMENT)
                    .getOptional(idPart).orElse(null);
            if (enchantment == null)
            {
                return Component.literal(variant);
            }
            // 与 stackFor 同一套夹取规则，避免"显示 99 级、实际造出 5 级"的错位
            level = clampLevel(enchantment, level);
            Holder<Enchantment> holder = access.registryOrThrow(Registries.ENCHANTMENT).wrapAsHolder(enchantment);
            return Enchantment.getFullname(holder, level);
        }
        if (item == Items.POTION || item == Items.SPLASH_POTION
                || item == Items.LINGERING_POTION || item == Items.TIPPED_ARROW)
        {
            if (access == null)
            {
                return Component.literal(variant);
            }
            var idPart = net.minecraft.resources.ResourceLocation.tryParse(variant);
            if (idPart == null)
            {
                return Component.literal(variant);
            }
            Potion potion = access.registryOrThrow(Registries.POTION).getOptional(idPart).orElse(null);
            if (potion == null)
            {
                return Component.literal(variant);
            }
            String base = translatePotion(idPart.getPath());
            // 不再拼「长效 / 强效」前缀：等级与时长统一由悬停提示的附加行给出
            return Component.literal(base);
        }
        if (item == Items.FIREWORK_ROCKET)
        {
            // 只写档位，不换算成秒：flightDuration 是档位，真实寿命还有随机项（见 flightLevel 注释）
            return Component.literal(flightLevel(variant) + " 档烟花");
        }
        if (item == Items.GOAT_HORN)
        {
            if (access == null)
            {
                return Component.literal(variant);
            }
            var idPart = net.minecraft.resources.ResourceLocation.tryParse(variant);
            if (idPart == null)
            {
                return Component.literal(variant);
            }
            Instrument instrument = access.registryOrThrow(Registries.INSTRUMENT).getOptional(idPart).orElse(null);
            return instrument == null ? Component.literal(variant) : Component.literal(idPart.toString());
        }
        if (item == Items.SUSPICIOUS_STEW)
        {
            if (access == null)
            {
                return Component.literal(variant);
            }
            var idPart = net.minecraft.resources.ResourceLocation.tryParse(variant);
            if (idPart == null)
            {
                return Component.literal(variant);
            }
            MobEffect effect = access.registryOrThrow(Registries.MOB_EFFECT).getOptional(idPart).orElse(null);
            return effect == null ? Component.literal(variant) : effect.getDisplayName();
        }
        return Component.literal(variant);
    }

    /**
     * 悬停提示里的「变体细节」那一行，按物品类型各自给要提示的信息：
     * <ul>
     *   <li>附魔书 —— 标题已经是「附魔书 · 锋利 V」，变种种类已在标题里，不再重复加行</li>
     *   <li>药水四兄弟 —— 每一档效果的等级与持续时间</li>
     *   <li>烟花火箭 —— 飞行时长</li>
     *   <li>山羊角 —— 这是哪一支号角（变种种类共 8 种）</li>
     *   <li>可疑的炖菜 —— 会获得的效果与时长</li>
     * </ul>
     * 不需要附加说明时返回空串。
     */
    public static String variantInfo(Item item, String variant, RegistryAccess access)
    {
        if (variant == null || variant.isEmpty())
        {
            return "";
        }
        if (item == Items.POTION || item == Items.SPLASH_POTION
                || item == Items.LINGERING_POTION || item == Items.TIPPED_ARROW)
        {
            return effectSummary(item, variant, access);
        }
        if (item == Items.FIREWORK_ROCKET)
        {
            // 只写档位；原版 item.minecraft.firework_rocket.flight 后面跟的也是这个数字
            return "飞行 " + flightLevel(variant) + " 档";
        }
        if (item == Items.SUSPICIOUS_STEW)
        {
            if (access == null)
            {
                return "";
            }
            var idPart = net.minecraft.resources.ResourceLocation.tryParse(variant);
            if (idPart == null)
            {
                return "";
            }
            MobEffect effect = access.registryOrThrow(Registries.MOB_EFFECT).getOptional(idPart).orElse(null);
            if (effect == null)
            {
                return "";
            }
            // 炖菜效果只有几 tick（饱和 7 tick = 0.35 秒），必须按秒带小数显示，
            // 不能像以前那样 /20 取整 —— 那会把 0.35 秒直接显示成 0 秒
            return effect.getDisplayName().getString() + " " + ACGTimeFormat.format(stewDuration(variant), 1.0F);
        }
        if (item == Items.GOAT_HORN)
        {
            if (access == null)
            {
                return "";
            }
            var idPart = net.minecraft.resources.ResourceLocation.tryParse(variant);
            if (idPart == null)
            {
                return "";
            }
            Instrument instrument = access.registryOrThrow(Registries.INSTRUMENT).getOptional(idPart).orElse(null);
            if (instrument == null)
            {
                return "";
            }
            int total = access.registryOrThrow(Registries.INSTRUMENT).size();
            return "山羊角（共 " + total + " 种）";
        }
        if (item == Items.ENCHANTED_BOOK)
        {
            // 标题已经是「附魔书 · 锋利 V」，再写等级是重复
            return "";
        }
        return "";
    }
}
