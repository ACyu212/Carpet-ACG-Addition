package com.acg.carpet.util;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.npc.villager.VillagerProfession;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 有交易表的村民职业（客户端与服务端共用）。
 *
 * <p>清单写死成 13 个职业。1.21 ~ 26.4 逐版本用 javap 核对过，
 * {@code VillagerProfession} 的常量一个没变（13 个会交易的，加 NONE / NITWIT 两个不交易的），
 * 所以各版本共用同一份清单，只按版本换 {@code identifier()} / {@code location()} 的写法。</p>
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
     */
    @SuppressWarnings("unchecked")
    private static final ResourceKey<VillagerProfession>[] TRADING = new ResourceKey[] {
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
            List<ResourceKey<VillagerProfession>> list = new ArrayList<>(List.of(TRADING));
            list.sort(Comparator.comparing(key -> key.identifier().toString()));
            cache = list;
            cached = list;
        }
        return cached;
    }

    /** 职业的显示名（走原版 entity.minecraft.villager.<path>）。 */
    public static Component displayName(ResourceKey<VillagerProfession> key)
    {
        return Component.translatable("entity.minecraft.villager." + key.identifier().getPath());
    }

    /** 职业按钮上的短名（取显示名首两字在中文里不好切，直接用全名）。 */
    public static String shortLabel(ResourceKey<VillagerProfession> key)
    {
        return displayName(key).getString();
    }
}
