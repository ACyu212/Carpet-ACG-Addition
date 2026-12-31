package com.acg.carpet.fakeplayer;

import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.Item;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** The trade screen supplies its client's resource manager. No game translations ship in the mod. */
public final class ACGItemNames
{
    private static Map<String, String> names = Map.of();

    private ACGItemNames() {}

    /** Read active packs in priority order when the screen opens or is reinitialized. */
    public static void load(ResourceManager resources)
    {
        Map<String, String> translations = new HashMap<>();
        var path = ResourceLocation.fromNamespaceAndPath("minecraft", "lang/zh_cn.json");
        for (var resource : resources.getResourceStack(path))
        {
            try (var reader = resource.openAsReader())
            {
                var json = JsonParser.parseReader(reader).getAsJsonObject();
                for (var entry : json.entrySet())
                {
                    String key = entry.getKey();
                    if ((key.startsWith("item.minecraft.") || key.startsWith("block.minecraft."))
                            && entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString())
                        translations.put(key, entry.getValue().getAsString());
                }
            }
            catch (IOException | RuntimeException ignored)
            {
                // A malformed optional pack must not prevent opening the trade screen.
            }
        }
        names = Map.copyOf(translations);
    }

    public static String get(Item item)
    {
        var id = BuiltInRegistries.ITEM.getKey(item);
        String key = id.getNamespace() + "." + id.getPath();
        String name = names.get("item." + key);
        return name != null ? name : names.get("block." + key);
    }

    public static String getOrId(Item item)
    {
        String name = get(item);
        return name != null ? name : BuiltInRegistries.ITEM.getKey(item).toString();
    }
}
