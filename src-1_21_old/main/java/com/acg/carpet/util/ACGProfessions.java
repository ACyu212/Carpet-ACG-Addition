package com.acg.carpet.util;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.npc.VillagerProfession;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 有交易表的村民职业（客户端与服务端共用）。
 *
 * <p>清单写死成 13 个职业。1.21 ~ 26.4 逐版本用 javap 核对过，
 * {@code VillagerProfession} 的常量一个没变（13 个会交易的，加 NONE / NITWIT 两个不交易的），
 * 所以各版本共用同一份清单，只按版本换 {@code identifier()} / {@code location()} 的写法。
 * 本树是 1.21 ~ 1.21.4，用 {@code location()}。</p>
 *
 * <p>不再读 {@code VillagerTrades.TRADES}：26.1 起原版把这个静态表删了，
 * 改成挂在职业上的数据驱动交易，客户端又不持有服务端注册表。</p>
 */
public final class ACGProfessions
{
    /**
     * 原版全部会交易的职业。
     *
     * <p>声明顺序无所谓（下面会按 id 重排），但必须完整 —— 漏一个，
     * 界面左侧就少一个职业按钮。</p>
     *
     * <p><b>为什么这里是 {@code VillagerProfession} 本体而不是 {@code ResourceKey}：</b>
     * 1.21 ~ 1.21.4 的 {@code VillagerProfession.ARMORER} 等常量类型是
     * {@code VillagerProfession} 对象本身；1.21.5 起才改成 {@code ResourceKey<VillagerProfession>}。
     * 本树用 {@link BuiltInRegistries#VILLAGER_PROFESSION} 的 {@code getResourceKey} 现取 key，
     * 对外仍然暴露 {@code ResourceKey} 形态，和 1.21.5+ 的调用点保持一致。</p>
     */
    private static final VillagerProfession[] TRADING = {
            VillagerProfession.ARMORER,
            VillagerProfession.BUTCHER,
            VillagerProfession.CARTOGRAPHER,
            VillagerProfession.CLERIC,
            VillagerProfession.FARMER,
            VillagerProfession.FISHERMAN,
            VillagerProfession.FLETCHER,
            VillagerProfession.LEATHERWORKER,
            VillagerProfession.LIBRARIAN,
            VillagerProfession.MASON,
            VillagerProfession.SHEPHERD,
            VillagerProfession.TOOLSMITH,
            VillagerProfession.WEAPONSMITH
    };

    private static List<ResourceKey<VillagerProfession>> cache;

    private ACGProfessions()
    {
    }

    /** 有交易表的职业，按 id 升序。 */
    public static List<ResourceKey<VillagerProfession>> keys()
    {
        List<ResourceKey<VillagerProfession>> cached = cache;
        if (cached == null)
        {
            List<ResourceKey<VillagerProfession>> list = new ArrayList<>(TRADING.length);
            for (VillagerProfession profession : TRADING)
            {
                // getResourceKey 在 1.21 ~ 1.21.4 全版本都是 Optional<ResourceKey<T>>。
                // 取不到就跳过 —— 宁可少一个按钮，也不要造一个假 key。
                BuiltInRegistries.VILLAGER_PROFESSION.getResourceKey(profession)
                        .ifPresent(list::add);
            }
            list.sort(Comparator.comparing(key -> key.location().toString()));
            cache = list;
            cached = list;
        }
        return cached;
    }

    /** 职业的显示名（走原版 entity.minecraft.villager.<path>）。 */
    public static Component displayName(ResourceKey<VillagerProfession> key)
    {
        return Component.translatable("entity.minecraft.villager." + key.location().getPath());
    }

    /** 职业按钮上的短名（取显示名首两字在中文里不好切，直接用全名）。 */
    public static String shortLabel(ResourceKey<VillagerProfession> key)
    {
        return displayName(key).getString();
    }
}
