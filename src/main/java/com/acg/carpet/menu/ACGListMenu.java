package com.acg.carpet.menu;

import carpet.utils.CommandHelper;
import com.acg.carpet.CarpetACGAdditionSettings;
import com.acg.carpet.fakeplayer.ACGItemLists;
import com.acg.carpet.fakeplayer.ACGTradeableItems;
import com.acg.carpet.util.ACGItemCatalog;
import com.acg.carpet.util.ACGItemOrder;
import com.acg.carpet.util.ACGListEntry;
import com.acg.carpet.util.ACGLog;
import com.acg.carpet.util.ACGProfessionOffers;
import com.acg.carpet.util.ACGProfessionOrder;
import com.acg.carpet.util.ACGProfessions;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 名单界面的服务端载体。
 *
 * <p>54 个格子只是"数据通道"：每格塞一张纸，纸上 NBT 带一段条目 key
 * （{@code acg_ids}，换行分隔）。格子分成两段：</p>
 * <ul>
 *   <li>0 .. 26 —— 当前页要显示的内容（总览页 = 名单本身，职业页 = 该职业能换到的东西）</li>
 *   <li>27 .. 53 —— 名单本身（职业页要靠它判断"哪些已经在名单里"，好做高亮）</li>
 * </ul>
 * <p>另带 {@code acg_page}（-1 = 总览页）与 {@code acg_kind}。客户端读这些自己排版。</p>
 *
 * <p>点击一律走"菜单按钮包"（{@link #clickMenuButton}），不做本地预测，
 * 所以不会出现物品悬在鼠标上、抖动、铁砧扣经验那一堆问题。</p>
 *
 * <p>payload 编码（必须与客户端一致）：</p>
 * <ul>
 *   <li>{@code 0 .. itemCount-1} —— 切换该物品的"整类"条目</li>
 *   <li>{@code VARIANT_BASE + itemIndex * VARIANT_STRIDE + variantIndex} —— 切换某个具体变体</li>
 *   <li>{@code PAGE_BASE + 0} —— 切到总览页</li>
 *   <li>{@code PAGE_BASE + 1 + professionIndex} —— 切到第几个职业页</li>
 * </ul>
 *
 * <p><b>变体 payload 里的 {@code variantIndex} 不是"客户端自己算的第几个"</b>，
 * 而是"服务端下发的那份可卖变体表里的第几项"（见 {@link #VARIANT_POOL_AUTHORITY}）。
 * 服务端收到后按这个下标去自己那份表里取回变体身份，取不到就拒绝 ——
 * 两端不再各算一份列表，所以不会出现"点 A 加成 B"。</p>
 */
public class ACGListMenu extends ChestMenu
{
    public static final int CARRIER_SLOTS = 54;

    /**
     * 每格最多塞几个条目 key（页内容与名单用）。
     * <p>
     * 曾经是 40（27 × 40 = 1080 条上限），超出部分静默丢弃：总览页看不到、
     * 职业页显示成"未加入"、点了没反应、也无法移除。提到 64 后上限 1728 条，
     * 远超实际需求；万一还是超出，{@link #refreshCarriers()} 会写警告日志，
     * 并把截断标记下发给客户端，客户端不再把"未显示"说成"未加入"。
     */
    private static final int IDS_PER_CARRIER = 64;

    /**
     * 每格最多塞几个全集条目。
     * <p>
     * 全集远超 27 格 × 40 条 = 1080 的上限，
     * 会导致排在后面的物品（rail / red_* / stone_* / wool 等）收不到、搜不到。
     * 这里单独用一个更大的值，不去动 {@link #IDS_PER_CARRIER}
     * （它管的是页内容和名单，改了会连带改变那两段的布局）。
     */
    private static final int IDS_PER_CATALOG_CARRIER = 64;

    /** 以下常量都放在 {@link ACGItemCatalog}，客户端只依赖那一个类。 */
    public static final int PAGE_SLOT_START = ACGItemCatalog.PAGE_SLOT_START;
    public static final int PAGE_SLOT_COUNT = ACGItemCatalog.PAGE_SLOT_COUNT;
    public static final int MEMBER_SLOT_START = ACGItemCatalog.MEMBER_SLOT_START;
    public static final int MEMBER_SLOT_COUNT = ACGItemCatalog.MEMBER_SLOT_COUNT;

    public static final String TAG_IDS = ACGItemCatalog.TAG_IDS;
    public static final String TAG_KIND = ACGItemCatalog.TAG_KIND;
    public static final String TAG_PAGE = ACGItemCatalog.TAG_PAGE;

    public static final int PAGE_OVERVIEW = ACGItemCatalog.PAGE_OVERVIEW;
    public static final int MEMBER_MARK = ACGItemCatalog.MEMBER_MARK;

    public static final int VARIANT_BASE = ACGItemCatalog.VARIANT_BASE;
    public static final int VARIANT_STRIDE = ACGItemCatalog.VARIANT_STRIDE;
    public static final int PAGE_BASE = ACGItemCatalog.PAGE_BASE;

    /**
     * 可卖变体表的 NBT 键。
     * <p>
     * 值必须与 {@link ACGItemCatalog#TAG_POOL} 一致。这里重新写一遍字面量而不是引用常量，
     * 是因为编译期常量会被内联 —— 引用与否生成的字节码完全一样，写死反而让"必须一致"这件事更显眼。
     */
    private static final String TAG_POOL = "acg_pool";

    /** 名单是否被截断（1 = 是；用 int 而不是 boolean，旧版 NBT API 读布尔值不便） */
    private static final String TAG_TRUNC = "acg_trunc";

    /** 服务端要直接告诉玩家的一句话（可空）。 */
    private static final String TAG_NOTICE = "acg_notice";

    private final Inventory ownerInventory;
    private int page = PAGE_OVERVIEW;
    /** 点击下标对应的物品列表（与下发给客户端的全集一致，懒加载并缓存） */
    private List<Item> catalogCache;

    public ACGListMenu(int syncId, Inventory playerInventory)
    {
        super(MenuType.GENERIC_9x6, syncId, playerInventory, new SimpleContainer(CARRIER_SLOTS), 6);
        this.ownerInventory = playerInventory;
        refreshCarriers();
    }

    public int page()
    {
        return this.page;
    }

    private MinecraftServer server()
    {
        if (this.ownerInventory == null || this.ownerInventory.player == null)
        {
            return null;
        }
        return this.ownerInventory.player.level().getServer();
    }

    private RegistryAccess registryAccess()
    {
        if (this.ownerInventory == null || this.ownerInventory.player == null)
        {
            return null;
        }
        return this.ownerInventory.player.level().registryAccess();
    }

    private Set<ACGListEntry> list()
    {
        return ACGItemLists.getTradeEntries();
    }

    /**
     * 点击下标所指向的物品列表 —— <b>必须与下发给客户端的搜索全集完全一致</b>，
     * 否则客户端点的第 N 个和服务端查的第 N 个是两个不同的物品。
     *
     * <p>搜索范围 = 所有村民能卖的东西（{@link ACGTradeableItems}）。</p>
     */
    private List<Item> catalog()
    {
        List<Item> cached = this.catalogCache;
        if (cached != null)
        {
            return cached;
        }
        Set<Item> tradeable = ACGTradeableItems.get(server());
        List<Item> list = new ArrayList<>(tradeable);
        list.sort(ACGItemOrder.COMPARATOR);
        this.catalogCache = list;
        return list;
    }

    /** 当前页要显示的条目。总览页 = 名单本身；职业页 = 该职业能换到的东西。 */
    public List<ACGListEntry> pageEntries()
    {
        if (this.page == PAGE_OVERVIEW)
        {
            return new ArrayList<>(list());
        }
        List<ResourceKey<VillagerProfession>> professions = ACGProfessions.keys();
        if (this.page < 0 || this.page >= professions.size())
        {
            return List.of();
        }
        return ACGProfessionOffers.entries(server(), professions.get(this.page));
    }

    /** 把当前页内容与名单本身都刷新进格子。 */
    public void refreshCarriers()
    {
        // 顺序决定界面排列与点击下标，客户端按收到的先后直接铺格子，
        // 所以这里必须用与展示一致的家族序（同族挨在一起），不能按 key 字典序。
        String kind = "tradelist";
        List<String> pageKeys = pageKeysForCarrier(kind);
        List<String> memberKeys = sortedKeys(list());

        writeRange(PAGE_SLOT_START, PAGE_SLOT_COUNT, pageKeys, kind);
        writeRange(MEMBER_SLOT_START, MEMBER_SLOT_COUNT, memberKeys, kind);
        // 搜索全集单独下发：范围只到"村民能卖的东西"为止。
        // 客户端搜索时按这份全集过滤，而不是各自去查注册表。
        writeCatalog();
    }

    /**
     * 页段内容的顺序。
     *
     * <p>职业页走 {@link ACGProfessionOrder} 的手工顺序（套装挨在一起）；
     * 总览页用原本的家族序。</p>
     *
     * <p>不管哪个职业、有没有自定义顺序，最后都会把绿宝石挪到末尾（见 {@link #emeraldLast}）。</p>
     */
    private List<String> pageKeysForCarrier(String kind)
    {
        List<ACGListEntry> entries = pageEntries();
        List<String> keys;

        if (this.page != PAGE_OVERVIEW)
        {
            List<ResourceKey<VillagerProfession>> professions = ACGProfessions.keys();
            keys = null;
            if (this.page >= 0 && this.page < professions.size())
            {
                String professionPath = professions.get(this.page).identifier().getPath();
                if (ACGProfessionOrder.hasOrder(professionPath))
                {
                    keys = new ArrayList<>(entries.size());
                    for (ACGListEntry entry : ACGProfessionOrder.sorted(entries, professionPath))
                    {
                        keys.add(entry.key());
                    }
                }
            }
            if (keys == null)
            {
                keys = sortedKeys(entries);
            }
            // 没登记自定义顺序的职业（农民、渔夫、图书管理员…）也要把绿宝石排最后
            return emeraldLast(keys);
        }
        // 总览页显示的是名单本身，让绿宝石收尾
        return emeraldLast(sortedKeys(entries));
    }

    /** 把绿宝石（含其变体写法）挪到列表末尾，其余保持原顺序。 */
    private static List<String> emeraldLast(List<String> keys)
    {
        List<String> rest = new ArrayList<>(keys.size());
        List<String> emeralds = new ArrayList<>();
        for (String key : keys)
        {
            if (isEmeraldKey(key))
            {
                emeralds.add(key);
            }
            else
            {
                rest.add(key);
            }
        }
        if (emeralds.isEmpty())
        {
            return keys;
        }
        rest.addAll(emeralds);
        return rest;
    }

    /** key 形如 {@code minecraft:emerald} 或 {@code minecraft:emerald#variant}。 */
    private static boolean isEmeraldKey(String key)
    {
        String id = key;
        int hash = id.indexOf('#');
        if (hash >= 0)
        {
            id = id.substring(0, hash);
        }
        return "minecraft:emerald".equals(id);
    }

    /** 把「这个界面能搜索/添加的物品范围」写进格子 NBT（{@link ACGItemCatalog#TAG_CATALOG}）。 */
    private void writeCatalog()
    {
        List<String> keys = new ArrayList<>();
        // 与 clickMenuButton 用同一个 catalog()，下标才对得上
        for (Item item : catalog())
        {
            keys.add(BuiltInRegistries.ITEM.getKey(item).toString());
        }

        // 全集可能有几百条，只能借用格子里的空槽位。
        // 页段和名单段的空槽都可以用；客户端读 acg_catalog 时不区分段落。
        // 有内容的格子（页内容 / 名单）绝不能覆盖。
        List<Integer> freeSlots = new ArrayList<>();
        for (int i = 0; i < CARRIER_SLOTS; i++)
        {
            if (this.slots.get(i).getItem().isEmpty())
            {
                freeSlots.add(i);
            }
        }

        // 可卖变体表这一格的内容：<b>空表也要下发</b>。
        // 只写"有内容时才写"的话，客户端读到的是"没下发"，只能退回全量变体（B5）。
        // 现在键始终存在：空串 = 服务端明确表示"没有可卖变体"。
        String poolJoined = String.join("\n", ACGTradeableItems.poolLines(server()));
        String notice = noticeText();
        boolean poolWritten = false;

        int chunk = 0;
        for (int slot : freeSlots)
        {
            int from = chunk * IDS_PER_CATALOG_CARRIER;
            if (from >= keys.size())
            {
                break;
            }
            int to = Math.min(keys.size(), from + IDS_PER_CATALOG_CARRIER);
            CompoundTag tag = new CompoundTag();
            tag.putString(ACGItemCatalog.TAG_CATALOG, String.join("\n", keys.subList(from, to)));
            // 可卖变体表与界面提示并进第一格：不再单独抢槽位，也就不会"抢不到就静默丢弃"（B4）
            if (chunk == 0)
            {
                tag.putString(TAG_POOL, poolJoined);
                tag.putInt(TAG_TRUNC, truncated() ? 1 : 0);
                if (!notice.isEmpty())
                {
                    tag.putString(TAG_NOTICE, notice);
                }
                poolWritten = true;
            }
            // 标记成"纯全集载体"：客户端不会把它当展示内容
            tag.putInt(ACGItemCatalog.TAG_PAGE, ACGItemCatalog.MEMBER_MARK);
            ItemStack carrier = new ItemStack(Items.PAPER);
            carrier.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            this.slots.get(slot).set(carrier);
            chunk++;
        }

        // 全集为空或一条都没写出去时，可卖表退回"自己占一格"（仍然优先保证下发，不静默丢）
        if (!poolWritten && chunk < freeSlots.size())
        {
            CompoundTag tag = new CompoundTag();
            tag.putString(TAG_POOL, poolJoined);
            tag.putInt(TAG_TRUNC, truncated() ? 1 : 0);
            if (!notice.isEmpty())
            {
                tag.putString(TAG_NOTICE, notice);
            }
            tag.putInt(ACGItemCatalog.TAG_PAGE, ACGItemCatalog.MEMBER_MARK);
            ItemStack carrier = new ItemStack(Items.PAPER);
            carrier.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            this.slots.get(freeSlots.get(chunk)).set(carrier);
            poolWritten = true;
        }

        // 连一个空槽都没有：只能记日志，界面拿不到提示（这是"54 格被名单+页内容占满"的极端情况）
        if (!poolWritten)
        {
            ACGLog.warn("tradelist 载体槽位耗尽：可卖变体表与界面提示都没下发（名单 "
                    + list().size() + " 条，页内容 " + pageEntries().size() + " 条）");
        }
    }

    /** 按物品家族序排列条目 key；同一物品的整类条目排在其变体前面。 */
    private static List<String> sortedKeys(Collection<ACGListEntry> entries)
    {
        List<ACGListEntry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator
                .comparing(ACGListEntry::item, ACGItemOrder.COMPARATOR)
                .thenComparing(entry -> entry.variant() == null ? "" : entry.variant()));
        List<String> keys = new ArrayList<>(sorted.size());
        for (ACGListEntry entry : sorted)
        {
            keys.add(entry.key());
        }
        return keys;
    }

    /** 把一批 key 按每格 {@link #IDS_PER_CARRIER} 个写进格子区间。 */
    private void writeRange(int start, int count, List<String> keys, String kind)
    {
        int capacity = count * IDS_PER_CARRIER;
        if (keys.size() > capacity)
        {
            // 以前这里静默丢弃，超出的条目界面看不到、点了没反应、也没法移除（B6）。
            // 现在至少留下现场：日志一条 + 界面提示一句（见 noticeText / TAG_TRUNC）。
            ACGLog.warn("tradelist 名单超出载体容量：" + keys.size() + " 条 > " + capacity
                    + " 条（" + count + " 格 × " + IDS_PER_CARRIER + "），超出的 "
                    + (keys.size() - capacity) + " 条不会显示，也无法在此界面移除");
        }
        for (int i = 0; i < count; i++)
        {
            int slot = start + i;
            int from = i * IDS_PER_CARRIER;
            if (from >= keys.size())
            {
                // 一条内容都没有：页段第一格留一张"空页标记"（只有 acg_page，没有 acg_ids）。
                //
                // 以前整段 set(EMPTY)，页段一格不剩 —— 客户端于是无从判断载体装的是哪一页，
                // 切到空页/别的页时只能拿上一页的数据猜，表现就是闪一下
                // 「这个职业暂时没有可换的东西」。带了标记，客户端才能在数据到达的第一帧
                // 认出"这就是目标页、它确实是空的"，而不是"数据还没到"。
                //
                // 只占页段第一格：客户端读页号只扫页段（见 ACGListScreen#readCarrierPage），
                // 名单段不需要标记，也就不多占全集/可卖表的空槽。
                if (i == 0 && slot < MEMBER_SLOT_START)
                {
                    CompoundTag marker = new CompoundTag();
                    marker.putString(TAG_KIND, kind);
                    marker.putInt(TAG_PAGE, this.page);
                    ItemStack paper = new ItemStack(Items.PAPER);
                    paper.set(DataComponents.CUSTOM_DATA, CustomData.of(marker));
                    this.slots.get(slot).set(paper);
                    continue;
                }
                this.slots.get(slot).set(ItemStack.EMPTY);
                continue;
            }
            int to = Math.min(keys.size(), from + IDS_PER_CARRIER);
            CompoundTag tag = new CompoundTag();
            tag.putString(TAG_IDS, String.join("\n", keys.subList(from, to)));
            tag.putString(TAG_KIND, kind);
            // 页段记页号，名单段记 MEMBER_MARK，客户端据此区分两段
            tag.putInt(TAG_PAGE, slot < MEMBER_SLOT_START ? this.page : MEMBER_MARK);
            ItemStack paper = new ItemStack(Items.PAPER);
            paper.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            this.slots.get(slot).set(paper);
        }
    }

    /** 名单条目数是否超出载体能装下的上限。 */
    private boolean truncated()
    {
        return list().size() > MEMBER_SLOT_COUNT * IDS_PER_CARRIER;
    }

    /**
     * 需要让玩家看到的一句话；没有异常情况时返回空串。
     * <p>
     * 走载体 NBT 而不是聊天栏：聊天消息在界面打开时会挡住搜索框，而且刷屏。
     */
    private String noticeText()
    {
        if (truncated())
        {
            return "名单已达上限（" + MEMBER_SLOT_COUNT * IDS_PER_CARRIER
                    + " 条），超出的条目不会显示、也无法在此界面移除";
        }
        return "";
    }

    /** 把变体 payload 编码成按钮号。 */
    public static int variantPayload(int itemIndex, int variantIndex)
    {
        return ACGItemCatalog.variantPayload(itemIndex, variantIndex);
    }

    /**
     * 可卖变体表的唯一权威来源：物品 → 村民实际能卖的变体身份列表。
     * <p>
     * <b>这张表是 A3 的全部依据。</b>服务端下发给客户端的（{@code acg_pool}）就是它，
     * 客户端建子行用的也是它，收到变体 payload 后回来的下标还是查它 ——
     * 全链路只有这一份列表，不存在"两端各算一份"。
     * <p>
     * 取不到服务端（例如玩家刚断开）时返回空表：变体一律拒绝，绝不退回全量。
     */
    private static Map<Item, List<String>> variantPool(MinecraftServer server)
    {
        if (server == null)
        {
            return Map.of();
        }
        Map<Item, List<String>> pool = ACGTradeableItems.pool(server);
        return pool == null ? Map.of() : pool;
    }

    /** 解码：返回 {-1, -1} 表示这不是变体 payload。 */
    public static int[] decodeVariant(int payload)
    {
        return ACGItemCatalog.decodeVariant(payload);
    }

    /** 把页号编码成按钮号；{@code professionIndex < 0} 表示总览页。 */
    public static int pagePayload(int professionIndex)
    {
        return ACGItemCatalog.pagePayload(professionIndex);
    }

    /** 解码页 payload；返回 {@code Integer.MIN_VALUE} 表示这不是页 payload。 */
    public static int decodePage(int payload)
    {
        return ACGItemCatalog.decodePage(payload);
    }

    private boolean commit(Player player, Set<ACGListEntry> next)
    {
        if (!ACGItemLists.save(next))
        {
            player.displayClientMessage(Component.literal("交易名单保存失败，本次修改未生效，请检查文件是否被占用或改动。"), false);
            return false;
        }
        refreshCarriers();
        return true;
    }

    @Override
    public boolean clickMenuButton(Player player, int id)
    {
        if (!(player instanceof ServerPlayer owner) || owner != ownerInventory.player || owner.containerMenu != this
                || !CommandHelper.canUseCommand(owner.createCommandSourceStack(), CarpetACGAdditionSettings.listCommands))
            return false;
        MinecraftServer server = player.level().getServer();

        // 翻页
        int targetPage = decodePage(id);
        if (targetPage != Integer.MIN_VALUE)
        {
            if (targetPage >= ACGProfessions.keys().size())
            {
                return false;
            }
            this.page = targetPage;
            refreshCarriers();
            return true;
        }

        // 变体
        int[] variant = decodeVariant(id);
        if (variant[0] >= 0)
        {
            List<Item> all = ACGItemCatalog.sortedAll();
            if (variant[0] >= all.size())
            {
                return false;
            }
            Item item = all.get(variant[0]);

            // A3：变体身份 <b>只能从这里重建</b>，绝不能按客户端发来的"第几个"去查全量变体表。
            //
            // 以前是 variantsOf(item, access).get(variant[1]) —— 两端各算一份顺序/内容都可能不同的
            // 列表，用同一串数字取，于是点 A 加成 B，且没有任何报错。
            //
            // 现在取的是「服务端自己下发给客户端的同一份可卖变体表」：
            // 客户端就是拿这张表建子行的，所以它发的下标只可能是这张表里的引用。
            // 表里没有这个物品 / 下标越界 / 身份为空 —— 一律拒绝，不静默放过。
            List<String> authority = variantPool(server).get(item);
            if (authority == null || variant[1] < 0 || variant[1] >= authority.size())
            {
                return false;
            }
            String variantKey = authority.get(variant[1]);
            if (variantKey == null || variantKey.isEmpty())
            {
                return false;
            }
            // 身份重建之后，再复核"这个物品本身能不能卖"——两条校验都要过
            if (server == null || !ACGTradeableItems.contains(server, item))
            {
                return false;
            }

            Set<ACGListEntry> set = new LinkedHashSet<>(list());
            // 整类已选中时，变体条目不允许再加（界面上也是灰的）
            if (ACGItemLists.hasParent(set, item))
            {
                return false;
            }
            if (ACGItemLists.hasVariant(set, item, variantKey))
            {
                set.remove(new ACGListEntry(item, variantKey));
            }
            else
            {
                set.add(new ACGListEntry(item, variantKey));
            }
            return commit(player, set);
        }

        // 整类
        List<Item> all = ACGItemCatalog.sortedAll();
        if (id < 0 || id >= all.size())
        {
            return false;
        }
        Item item = all.get(id);
        Set<ACGListEntry> set = new LinkedHashSet<>(list());
        if (ACGItemLists.hasParent(set, item))
        {
            set.remove(new ACGListEntry(item, null));
        }
        else
        {
            if (server != null && !ACGTradeableItems.contains(server, item))
            {
                player.displayClientMessage(
                        Component.literal("该物品无法通过村民交易获得，不能加入 tradelist"), false);
                return false;
            }
            // 加整类时顺手清掉该物品的所有散变体，避免"父 + 子"共存的自相矛盾状态
            set.removeIf(entry -> entry.item() == item && !entry.isParent());
            set.add(new ACGListEntry(item, null));
        }
        return commit(player, set);
    }

    /** 界面只读，格子的原版点击行为全部吞掉，避免客户端拿物品。 */
    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player)
    {
        // 故意空实现
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return (player instanceof ServerPlayer) && player.containerMenu == this;
    }
}
