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
 * <p>26.4 起交易表不再是 {@code VillagerTrades.TRADES} 那张类静态 Map
 * （交易改成了数据驱动，按职业+等级的标签分组），没有现成的 keySet 可抄，
 * 所以这里直接写死那 13 个有交易的职业。NITWIT 与 NONE 本来就没有交易，不列。</p>
 */
public final class ACGProfessions
{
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
            List<ResourceKey<VillagerProfession>> list = new ArrayList<>(List.of(
                    VillagerProfession.ARMORER, VillagerProfession.BUTCHER,
                    VillagerProfession.CARTOGRAPHER, VillagerProfession.CLERIC,
                    VillagerProfession.FARMER, VillagerProfession.FISHERMAN,
                    VillagerProfession.FLETCHER, VillagerProfession.LEATHERWORKER,
                    VillagerProfession.LIBRARIAN, VillagerProfession.MASON,
                    VillagerProfession.SHEPHERD, VillagerProfession.TOOLSMITH,
                    VillagerProfession.WEAPONSMITH));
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
