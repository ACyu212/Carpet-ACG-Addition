package com.acg.carpet.util;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 名单里的一条：物品 + 可选变体条件。
 *
 * 变体为 null 表示"整类"（该物品的所有变体都算），对应配置文件里不带 {@code #} 的写法；
 * 变体非 null 表示只匹配某一个具体变体，对应 {@code minecraft:enchanted_book#minecraft:mending:1}。
 *
 * 注意：{@link ItemStack#is(Item)} 一族完全不看组件，所以变体匹配必须自己读组件，
 * 具体比较逻辑在 {@link ACGVariants}，且全程不需要 RegistryAccess（用 getRegisteredName 比对 id）。
 */
public final class ACGListEntry
{
    private final Item item;

    /** null = 整类 */
    private final String variant;

    public ACGListEntry(Item item, String variant)
    {
        this.item = item;
        this.variant = (variant == null || variant.isEmpty()) ? null : variant;
    }

    public Item item()
    {
        return this.item;
    }

    /** null 表示整类。 */
    public String variant()
    {
        return this.variant;
    }

    public boolean isParent()
    {
        return this.variant == null;
    }

    public String itemId()
    {
        return BuiltInRegistries.ITEM.getKey(this.item).toString();
    }

    /** 写进配置文件 / 格子 NBT 的稳定字符串。 */
    public String key()
    {
        return this.variant == null ? itemId() : itemId() + "#" + this.variant;
    }

    /** 解析 {@code id} 或 {@code id#variant}；物品无效返回 null。 */
    public static ACGListEntry parse(String raw)
    {
        if (raw == null)
        {
            return null;
        }
        String text = raw.trim();
        if (text.isEmpty())
        {
            return null;
        }
        int hash = text.indexOf('#');
        String idPart = hash < 0 ? text : text.substring(0, hash);
        String variantPart = hash < 0 ? null : text.substring(hash + 1);
        ResourceLocation id = ResourceLocation.tryParse(idPart);
        if (id == null)
        {
            return null;
        }
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        if (item == null)
        {
            return null;
        }
        return new ACGListEntry(item, variantPart);
    }

    /** 这个堆是否命中本条目。 */
    public boolean matches(ItemStack stack)
    {
        if (stack == null || stack.isEmpty() || !stack.is(this.item))
        {
            return false;
        }
        return this.variant == null || ACGVariants.matchesVariant(stack, this.item, this.variant);
    }

    @Override
    public boolean equals(Object o)
    {
        if (this == o)
        {
            return true;
        }
        if (!(o instanceof ACGListEntry other))
        {
            return false;
        }
        return this.item == other.item && java.util.Objects.equals(this.variant, other.variant);
    }

    @Override
    public int hashCode()
    {
        return System.identityHashCode(this.item) * 31 + (this.variant == null ? 0 : this.variant.hashCode());
    }

    @Override
    public String toString()
    {
        return key();
    }
}
