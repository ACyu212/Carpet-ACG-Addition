package com.acg.carpet.client;

import com.acg.carpet.fakeplayer.ACGItemNames;
import com.acg.carpet.util.ACGItemCatalog;
import com.acg.carpet.util.ACGItemOrder;
import com.acg.carpet.util.ACGListEntry;
import com.acg.carpet.util.ACGProfessions;
import com.acg.carpet.util.ACGVariants;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 名单界面（自绘）。
 *
 * <p>界面本身不画箱子，54 个格子只当数据管道：0..26 是当前页内容，
 * 27..53 是名单本身。点击全部走菜单按钮包，不做本地预测，
 * 所以不会把物品拿到光标上、不会抖动、也不会触发铁砧扣经验那套。</p>
 *
 * <p>网格左右各挂一列职业按钮（左上角是总览），点一下换页。</p>
 */
public class ACGListScreen extends Screen
{
    private static final String TITLE_TRADE = "交易名单";

    private static final int COLS = 8;
    private static final int CELL = 24;
    private static final int ICON = 16;
    private static final int VISIBLE_ROWS = 6;
    private static final int PAD = 12;
    private static final int SEARCH_H = 20;
    private static final int HEADER_H = 50;
    private static final int GRID_W = COLS * CELL;
    private static final int GRID_H = VISIBLE_ROWS * CELL;
    private static final int SCROLL_W = 3;
    private static final int GAP = 6;

    /** 职业按钮 16×16，间距 2；7 个 126，正好塞进 144 高的网格。 */
    private static final int BTN_H = 18;
    /** 按钮被压到最扁时的下限：再薄就点不准了 */
    private static final int BTN_H_MIN = 12;
    /** 侧边按钮宽度：屏幕够宽才画职业名，否则退化成纯图标（避免面板超出屏幕） */
    private static final int BTN_W_WIDE = 72;
    private static final int BTN_W_NARROW = 20;
    private static final int BTN_GAP = 2;

    private static final int COLOR_SHADE = 0xC0101216;
    private static final int COLOR_PANEL = 0xF01A1E24;
    private static final int COLOR_FIELD = 0xC00B0E13;
    private static final int COLOR_EDGE = 0xFF2E3742;
    private static final int COLOR_ACCENT = 0xFF4FD1C5;
    private static final int COLOR_SLOT = 0x30FFFFFF;
    private static final int COLOR_SLOT_HOVER = 0x60FFFFFF;
    private static final int COLOR_MARKED = 0x554FD1C5;
    private static final int COLOR_TEXT = 0xFFE6EDF3;
    private static final int COLOR_DIM = 0xFF8B98A5;
    /** 警告色（名单已达上限、读不到可卖表这类"必须让玩家知道但不是崩溃"的提示） */
    private static final int COLOR_WARN = 0xFFFF8A65;

    private final AbstractContainerMenu menu;
    private EditBox searchField;
    private String query = "";

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int gridX;
    private int gridY;
    private int leftX;
    private int rightX;
    private int scrollX;

    private int page = ACGItemCatalog.PAGE_OVERVIEW;
    private double scrollPx;
    private double maxScroll;
    private boolean draggingBar;
    private double grabOffset;
    private int btnW = BTN_W_WIDE;

    private final Set<String> memberKeys = new LinkedHashSet<>();
    private final Set<String> expanded = new LinkedHashSet<>();
    private List<Row> rows = List.of();
    /** 服务端下发的搜索全集（懒加载并缓存；换页不重建） */
    private List<Item> catalogCache;
    /** 服务端下发的「物品 → 村民实际能卖的变体」；null 表示还没读 */
    private Map<String, List<String>> poolCache;
    /** 堆栈缓存：渲染层每帧每格都要一个图标堆，附魔书/药水那条分支每次都要查注册表 */
    private final Map<String, ItemStack> stackCache = new HashMap<>();
    /** 服务端下发的提示语（空串 = 没有要提示的） */
    private String notice = "";
    /** 服务端是否已把名单写满（true 时"未显示"不等于"未加入"） */
    private boolean truncated;
    /** 本次重建是否遇到"可卖变体表还没下发"（决定要不要提示"暂时读不到"） */
    private boolean poolMissing;

    /**
     * 载体里当前装着的页号（由服务端的页标记读出，见 {@link #readCarrierPage()}）。
     * {@link Integer#MIN_VALUE} = 读不到（老服务端，或数据还没到）。
     * <p>
     * 每次绘制前刷新。空态文案靠它判断是真空还是没拿到 —— 见 {@link #isCarrierForCurrentPage()}。
     */
    private int carrierPage = Integer.MIN_VALUE;
    /**
     * 已经点了职业按钮、但服务端还没把目标页的载体发下来。
     * <p>
     * 切页是「本地先切、服务端下一批包才到」：这一两帧里载体还是上一页的内容。
     * 拿上一页的内容按新页重排，就会出现「这个职业暂时没有可换的东西」
     * （上一页为空时必然如此）或者闪一下上一页的物品。
     * 这段等待期不重建行，也不把空态说成"这个职业没有可换的东西"。
     */
    private boolean pagePending;
    /** 进入等待的时刻；超过 {@link #PAGE_PENDING_TIMEOUT_MS} 就不再阻塞重建 */
    private long pagePendingAt;

    /**
     * 每帧都会 render，用这组签名判断数据是否变化，避免每帧重新解析 NBT。
     * <p>
     * 注意：签名只覆盖"条目段"，不含可卖变体表那种大字符串 —— 见 {@link #signature}。
     */
    private long sigPage;
    private long sigMember;
    private String builtQuery;
    private int builtPage = Integer.MIN_VALUE;
    /** 展开集合的版本号：以前每帧 String.join 一次，现在只在真正变化时自增 */
    private int expandedVersion;
    private int builtExpanded = -1;
    private boolean built;

    /**
     * 签名计算的最小间隔（毫秒）。
     * <p>
     * 以前每帧都跑一遍：两个 27 格的循环 + 每格一次深拷贝，60 fps 下就是每秒 120 次白干。
     * 载体内容只会在"点了 / 换页了 / 别人改了名单"时变，80ms 一次完全够用，
     * 而本地动作会直接 {@link #invalidate()} 强制重算，所以操作手感不受影响。
     */
    private static final long SIGNATURE_INTERVAL_MS = 80L;
    /** 下一次允许做签名比对的时间点（{@link System#currentTimeMillis()} 基准） */
    private long nextSignatureAt;

    /**
     * 等切页载体下发的容忍上限（毫秒）。
     * <p>
     * 正常一到两个 tick 就到，这里留足余量；真等到超时就不再等 ——
     * 否则服务端没应答（点了被拒、包丢了）时界面会永远停在「载入中…」。
     */
    private static final long PAGE_PENDING_TIMEOUT_MS = 1000L;

    public ACGListScreen(AbstractContainerMenu menu)
    {
        super(Component.literal(TITLE_TRADE));
        this.menu = menu;
    }

    /** 列表里的一行：可能是整类、可能是某个具体变体、也可能是展开出来的子行。 */
    private static final class Row
    {
        final ACGListEntry entry;
        final Item item;
        final String variant;
        final int globalIndex;
        final int variantIndex;
        final boolean expandable;
        final boolean child;
        final boolean open;
        /** 父格：本页里该物品实际出现了几种变体（职业页 = 村民真卖的那几种），0 表示按全量算 */
        final int variantCount;

        Row(ACGListEntry entry, int globalIndex, int variantIndex, boolean expandable, boolean child, boolean open)
        {
            this(entry, globalIndex, variantIndex, expandable, child, open, 0);
        }

        Row(ACGListEntry entry, int globalIndex, int variantIndex, boolean expandable, boolean child, boolean open,
            int variantCount)
        {
            this.entry = entry;
            this.item = entry.item();
            this.variant = entry.variant();
            this.globalIndex = globalIndex;
            this.variantIndex = variantIndex;
            this.expandable = expandable;
            this.child = child;
            this.open = open;
            this.variantCount = variantCount;
        }
    }

    @Override
    protected void init()
    {
        ACGItemNames.load(Minecraft.getInstance().getResourceManager());
        this.panelH = HEADER_H + GRID_H + PAD;
        // 屏幕太窄时收起职业名，只留图标，否则面板会顶出屏幕
        this.btnW = this.width >= PAD + BTN_W_WIDE + GAP + GRID_W + GAP + SCROLL_W + GAP + BTN_W_WIDE + PAD + 8
                ? BTN_W_WIDE : BTN_W_NARROW;
        this.panelW = PAD + this.btnW + GAP + GRID_W + GAP + SCROLL_W + GAP + this.btnW + PAD;
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;
        this.gridY = this.panelY + HEADER_H;
        this.leftX = this.panelX + PAD;
        this.gridX = this.panelX + PAD + this.btnW + GAP;
        this.scrollX = this.gridX + GRID_W + GAP;
        this.rightX = this.scrollX + SCROLL_W + GAP;

        int searchY = this.panelY + 20;
        int searchW = this.panelW - PAD * 2;
        this.searchField = new EditBox(this.font, this.panelX + PAD, searchY, searchW, SEARCH_H,
                Component.literal("搜索"));
        this.searchField.setBordered(false);
        this.searchField.setMaxLength(50);
        // 文字与提示都由 drawSearchText 自己画（带内边距、垂直居中），这里把 EditBox 自己画的
        // 文字设成全透明，避免两套文字叠在一起。
        this.searchField.setTextColor(0x00000000);
        this.searchField.setHint(Component.empty());
        this.searchField.setValue(this.query);
        this.searchField.setResponder(value ->
        {
            this.query = value == null ? "" : value.trim();
            this.scrollPx = 0.0;
            // 搜索词变了要立刻重算，不能等节流窗口
            invalidate();
        });
        // 必须走 addRenderableWidget（而不是 addWidget）：EditBox 只有在真正被渲染时，
        // IMBlocker 才会把它的 recentRenderTime 更新、判定它"可见"，进而把输入法交给它。
        // 用 addWidget 的话控件永远不渲染 —— 界面上看不出区别（文字是我们自绘的），
        // 但输入法会一直不生效，只能靠先按 Win 键再按两下 Shift 手动切中文。
        this.addRenderableWidget(this.searchField);
        this.setInitialFocus(this.searchField);
        this.searchField.setFocused(true);

        this.built = false;
        // 界面重新打开时菜单内容是新的，全集缓存必须重建，否则下标会指向旧的格子数据
        this.catalogCache = null;
        this.poolCache = null;
        this.stackCache.clear();
        this.expandedVersion++;
        rebuildIfNeeded();
    }

    private RegistryAccess access()
    {
        Minecraft mc = this.minecraft;
        if (mc == null || mc.level == null)
        {
            return null;
        }
        return mc.level.registryAccess();
    }

    /**
     * 该物品可展开的变体 —— <b>只来自服务端下发的可卖表</b>。
     *
     * <p>这是 A3 方案（服务端权威表）的客户端一半：界面上出现的每一个变体，
     * 都必须是服务端那份 {@code acg_pool} 里的某一项，且顺序与之一致。
     * 于是客户端发出的下标天然是"服务端列表里的引用"，服务端按同一张表取回身份即可，
     * 两端不可能各算一份、也就不会点 A 加成 B。</p>
     *
     * <p><b>曾经这里还有一个 {@code variantsOf(item)}：</b>客户端自己按注册表全量展开一份
     * 变体列表，再用 {@code indexOf} 取"第几个"发给服务端。那份代码已经删掉 ——
     * 只要它还在，就会被误用回去，A3 的毛病立刻复活。</p>
     *
     * <p><b>三种情况必须分开</b>：
     * <ul>
     *   <li>表还没下发（{@link ACGItemCatalog#readPool} 返回 {@code null}）→ 返回 {@code null}。
     *       <b>不再退回客户端自己算的全量变体</b>：那会让"缺数据"变成"列出村民不卖的变体"，
     *       与全局兜底策略冲突。调用方据此不画三角、并在展开处给出提示。</li>
     *   <li>表已下发但没有该物品 → 村民确实不卖，返回空列表（正常结果）。</li>
     *   <li>表已下发且有该物品 → 返回服务端给的那串身份。</li>
     * </ul>
     *
     * @return {@code null} 表示"读不到服务端数据"；空列表表示"村民不卖"
     */
    private List<String> sellableVariants(Item item)
    {
        Map<String, List<String>> shipped = this.poolCache;
        if (shipped == null)
        {
            shipped = ACGItemCatalog.readPool(this.menu);
            if (shipped == null)
            {
                // 不缓存 null：下个 tick 可能就到了
                return null;
            }
            this.poolCache = shipped;
        }
        List<String> variants = shipped.get(keyOf(item));
        return variants == null ? List.of() : variants;
    }

    /**
     * 读服务端写在载体上的提示语与"名单已满"标记。
     * <p>
     * 只在 {@link #rebuild()} 里调用一次（重建时允许 copyTag），不进每帧路径。
     * 键名与 {@code ACGListMenu} 的 {@code TAG_NOTICE} / {@code TAG_TRUNC} 一致；
     * 这里写死字面量而不引用对方常量 —— 那两个是 private，而
     * {@code ACGItemCatalog} 只公开了数据段的键，且它不归本次改动管。
     */
    private void readServerNotices()
    {
        String text = "";
        boolean cut = false;
        if (this.menu != null)
        {
            int limit = Math.min(this.menu.slots.size(), ACGItemCatalog.CARRIER_SLOT_COUNT);
            for (int i = 0; i < limit; i++)
            {
                ItemStack stack = this.menu.slots.get(i).getItem();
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
                if (text.isEmpty())
                {
                    text = tag.getStringOr("acg_notice", "");
                }
                if (tag.getIntOr("acg_trunc", 0) != 0)
                {
                    cut = true;
                }
                if (!text.isEmpty() && cut)
                {
                    break;
                }
            }
        }
        this.notice = text;
        this.truncated = cut;
    }

    private String keyOf(Item item)
    {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    /** 服务端下发的「搜索全集」；没下发时退回全量注册表（老服务端兼容）。 */
    private List<Item> catalog()
    {
        if (this.catalogCache != null)
        {
            return this.catalogCache;
        }
        Set<Item> fromServer = ACGItemCatalog.readCatalog(this.menu);
        List<Item> list = fromServer.isEmpty()
                ? new ArrayList<>(ACGItemCatalog.sortedAll())
                : new ArrayList<>(fromServer);
        // 统一按家族序排，保证同族物品挨在一起
        list.sort(ACGItemOrder.COMPARATOR);
        this.catalogCache = list;
        return list;
    }

    /**
     * 把一段格子内容压成 64 位签名。
     *
     * <p><b>这里不做任何复制。</b>早期写法是 {@code data.copyTag().getStringOr(TAG_IDS, "")}，
     * 每格每帧都要 new 一个 HashMap + 一个 CompoundTag；而其中"可卖变体表"那格装着 6~10 KB，
     * 全集格每格约 2 KB —— 但这些内容压根不参与哈希，纯属白算。</p>
     *
     * <p>现在改用 {@link CustomData#hashCode()}：它直接把哈希委托给底层 {@code CompoundTag}，
     * <b>零复制</b>；NBT 字符串的哈希又由 {@link String}
     * 自己缓存，重复调用近乎零成本。物品标识也从 {@code getKey(item).toString()}
     * （每格每次 new 一个 String）换成 {@link System#identityHashCode}（物品是注册表单例）。</p>
     */
    private long signature(int start, int count)
    {
        long hash = 1125899906842597L;
        if (this.menu == null)
        {
            return hash;
        }
        int to = Math.min(this.menu.slots.size(), start + count);
        for (int i = start; i < to; i++)
        {
            ItemStack stack = this.menu.slots.get(i).getItem();
            if (stack.isEmpty())
            {
                hash = hash * 31 + 7;
                continue;
            }
            hash = hash * 31 + System.identityHashCode(stack.getItem());
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            if (data != null)
            {
                // 零拷贝：不含 getStringOr / copyTag，也就不会碰到那几个 KB 的字符串
                hash = hash * 31 + data.hashCode();
            }
        }
        return hash;
    }

    /** 本地动作（点击、换页、改搜索词）之后强制下一次 render 重算，不受节流影响。 */
    private void invalidate()
    {
        this.built = false;
        this.nextSignatureAt = 0L;
    }

    /**
     * 读载体里当前装着的页号。
     * <p>
     * 只扫页段（0..26）：名单段（27..53）的标记恒为 {@link ACGItemCatalog#MEMBER_MARK}，
     * 全集 / 可卖表载体只是借空槽下发，都不代表"这一页是哪一页"。
     * <p>
     * 正常内容格带 {@code acg_ids}；不带 ids、也不带全集 / 可卖表的纸，
     * 是服务端为「这一页确实是空的」专门留的页标记（见 {@code ACGListMenu#writeRange}）。
     *
     * @return 页号；{@link Integer#MIN_VALUE} 表示页段没有任何页标记（还不知道是哪一页）
     */
    private int readCarrierPage()
    {
        if (this.menu == null)
        {
            return Integer.MIN_VALUE;
        }
        int limit = Math.min(this.menu.slots.size(),
                ACGItemCatalog.PAGE_SLOT_START + ACGItemCatalog.PAGE_SLOT_COUNT);
        for (int i = ACGItemCatalog.PAGE_SLOT_START; i < limit; i++)
        {
            ItemStack stack = this.menu.slots.get(i).getItem();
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
            // 全集 / 可卖表载体借的是空槽，带着 MEMBER_MARK，不算页标记
            if (tag.contains(ACGItemCatalog.TAG_CATALOG) || tag.contains(ACGItemCatalog.TAG_POOL))
            {
                continue;
            }
            if (!tag.contains(ACGItemCatalog.TAG_PAGE))
            {
                continue;
            }
            return tag.getIntOr(ACGItemCatalog.TAG_PAGE, Integer.MIN_VALUE);
        }
        return Integer.MIN_VALUE;
    }

    /**
     * 载体里装的是不是"当前这一页"。
     * <p>
     * 空态文案的判据必须比"rows 为空"精确，否则切页那几帧会把
     * 「数据还没到」说成「这个职业没有可换的东西」。三种情况：
     * <ul>
     *   <li>载体的页号正好等于当前页 → 是（真空页就是真空页，照实说）；</li>
     *   <li>总览页且页段读不到标记 → 当作是：名单为空的总览页本来就没有内容格，
     *       不能因为读不到标记就把默认的空总览说成"还在载入"；</li>
     *   <li>其余（载体还是上一页 / 压根读不到）→ 不是，属于数据没到。</li>
     * </ul>
     */
    private boolean isCarrierForCurrentPage()
    {
        if (this.carrierPage == this.page)
        {
            return true;
        }
        return this.carrierPage == Integer.MIN_VALUE && this.page == ACGItemCatalog.PAGE_OVERVIEW;
    }

    /**
     * 推进「等切页数据」的状态：载体已经换到目标页就结束等待。
     * <p>
     * <b>故意不设超时就放弃</b>：超时后拿旧页的空数据重画，画出来的恰恰是
     * 「这个职业暂时没有可换的东西」—— 那等于把要修的 bug 又放回来了。
     * 等不到数据时，{@link #rebuildIfNeeded()} 会照旧用旧行，空态文案由
     * {@link #isCarrierForCurrentPage()} 判成"载入中"，不会误报成"这个职业没有"。
     */
    private void syncPendingPage()
    {
        this.carrierPage = readCarrierPage();
        if (!this.pagePending)
        {
            return;
        }
        if (this.carrierPage == this.page
                || (this.carrierPage == Integer.MIN_VALUE && this.page == ACGItemCatalog.PAGE_OVERVIEW))
        {
            this.pagePending = false;
        }
    }

    private void rebuildIfNeeded()
    {
        // 切页后服务端的数据要下一个 tick 才随菜单包到达，这一两帧里载体还是上一页的内容。
        // 此时绝不重建：重建只会拿到旧内容 —— 旧内容为空时，画出来的正是
        // 「这个职业暂时没有可换的东西」。保留上一批行，等数据到了再换。
        syncPendingPage();
        if (this.pagePending && System.currentTimeMillis() - this.pagePendingAt < PAGE_PENDING_TIMEOUT_MS)
        {
            return;
        }
        long now = System.currentTimeMillis();
        if (this.built && now < this.nextSignatureAt)
        {
            // 节流窗口内：连签名都不算，直接复用上一批行
            return;
        }
        this.nextSignatureAt = now + SIGNATURE_INTERVAL_MS;

        long pageSig = signature(ACGItemCatalog.PAGE_SLOT_START, ACGItemCatalog.PAGE_SLOT_COUNT);
        long memberSig = signature(ACGItemCatalog.MEMBER_SLOT_START, ACGItemCatalog.MEMBER_SLOT_COUNT);
        if (this.built
                && pageSig == this.sigPage
                && memberSig == this.sigMember
                && this.query.equals(this.builtQuery)
                && this.page == this.builtPage
                && this.expandedVersion == this.builtExpanded)
        {
            return;
        }
        this.built = true;
        this.sigPage = pageSig;
        this.sigMember = memberSig;
        this.builtQuery = this.query;
        this.builtPage = this.page;
        this.builtExpanded = this.expandedVersion;
        rebuild();
    }

    private void rebuild()
    {
        // 服务端下发了两段：当前页内容 + 名单本身
        List<ACGListEntry> pageEntries = new ArrayList<>(
                ACGItemCatalog.readEntries(this.menu, ACGItemCatalog.PAGE_SLOT_START, ACGItemCatalog.PAGE_SLOT_COUNT));
        Set<ACGListEntry> members = ACGItemCatalog.readEntries(
                this.menu, ACGItemCatalog.MEMBER_SLOT_START, ACGItemCatalog.MEMBER_SLOT_COUNT);

        // 服务端状态：提示语 + 是否截断。只在重建时读一次，不进每帧路径
        readServerNotices();
        this.poolMissing = false;

        this.memberKeys.clear();
        for (ACGListEntry entry : members)
        {
            this.memberKeys.add(entry.key());
        }

        boolean searching = !this.query.isEmpty();
        String q = this.query.toLowerCase(Locale.ROOT);

        List<ACGListEntry> entries = new ArrayList<>();
        if (!searching)
        {
            entries.addAll(pageEntries);
        }
        else if (this.page == ACGItemCatalog.PAGE_OVERVIEW)
        {
            // 总览页搜索：在服务端下发的「搜索全集」里找工作，命中即列出整类。
            // 搜索全集 = 村民能卖的东西。
            // 编号（点击用的下标）仍然是全量注册表，见 rebuild() 里的 indexOf。
            for (Item item : catalog())
            {
                if (ACGItemCatalog.matches(item, q))
                {
                    entries.add(new ACGListEntry(item, null));
                }
            }
        }
        else
        {
            // 职业页搜索：在"这个职业能换到的东西"里过滤，保留变体信息
            for (ACGListEntry entry : pageEntries)
            {
                if (matchesEntry(entry, q))
                {
                    entries.add(entry);
                }
            }
        }

        // 按物品归并：有变体的物品永远只占一格（父格），变体都在展开后出现，
        // 这样职业页里那些"精确变体条目"也不会散成一堆格子。
        Map<Item, List<ACGListEntry>> grouped = new LinkedHashMap<>();
        for (ACGListEntry entry : entries)
        {
            grouped.computeIfAbsent(entry.item(), it -> new ArrayList<>()).add(entry);
        }

        List<Row> list = new ArrayList<>();
        for (Map.Entry<Item, List<ACGListEntry>> group : grouped.entrySet())
        {
            Item item = group.getKey();
            // 下标沿用全量注册表编号：服务端 clickMenuButton 也用同一套，两边必须一致。
            // "tradelist 只能加村民能卖的物品"由服务端 ACGTradeableItems.contains 校验，
            // 不靠这里限定 —— 这里只是决定搜索栏能搜到哪些，不影响编号。
            int global = ACGItemCatalog.indexOf(item);
            if (global < 0)
            {
                continue;
            }
            if (!ACGVariants.hasVariants(item))
            {
                for (ACGListEntry entry : group.getValue())
                {
                    if (entry.variant() == null)
                    {
                        list.add(new Row(entry, global, -1, false, false, false));
                    }
                }
                continue;
            }

            // 这一页里出现的变体（职业页就是村民实际卖的那几种）
            List<String> present = new ArrayList<>();
            for (ACGListEntry entry : group.getValue())
            {
                if (entry.variant() != null && !present.contains(entry.variant()))
                {
                    present.add(entry.variant());
                }
            }

            boolean open = this.expanded.contains(keyOf(item));

            // 先算出这次展开真正要显示的变体，再决定父行是否可展开、提示写几种
            // （父行必须在 children 之前确定，否则会出现"有三角、点开全空"）
            //
            // 变体一律以服务端那份可卖表为准（A3）。以前这里用 variantsOf(item)
            // 自己算一份全量列表、再用 indexOf 取"第几个"发给服务端，
            // 两端列表只要有一处不同就会点 A 加成 B。
            List<String> authority = sellableVariants(item);
            if (authority == null)
            {
                // 服务端还没下发可卖表：不画三角、不放子行，由 rebuild 统一置提示标志
                this.poolMissing = true;
                list.add(new Row(new ACGListEntry(item, null), global, -1, false, false, false));
                continue;
            }

            // 职业页优先用这一页里出现的变体（顺序即服务端下发的页内顺序），
            // 但它们必须能在服务端的可卖表里找到对应的位置，否则点了服务端也会拒
            List<String> children = new ArrayList<>();
            List<Integer> childIndices = new ArrayList<>();
            for (String variant : present.isEmpty() ? authority : present)
            {
                int index = authority.indexOf(variant);
                if (index < 0)
                {
                    // 页内出现、可卖表里没有：两端数据不自洽，宁可不显示也不发一个必被拒的下标
                    continue;
                }
                children.add(variant);
                childIndices.add(index);
            }

            ACGListEntry parentEntry = new ACGListEntry(item, null);
            int childCount = children.size();
            // 没有可展开的变体就不画三角
            list.add(new Row(parentEntry, global, -1, childCount > 0, false, open, childCount));
            if (!open || childCount == 0)
            {
                continue;
            }

            for (int i = 0; i < childCount; i++)
            {
                // variantIndex 这里是「服务端可卖表里的下标」，不是客户端自算位置
                list.add(new Row(new ACGListEntry(item, children.get(i)), global, childIndices.get(i),
                        false, true, false));
            }
        }
        this.rows = list;
    }

    private boolean matchesEntry(ACGListEntry entry, String q)
    {
        Item item = entry.item();
        String variant = entry.variant();
        String name = variant == null
                ? ACGItemNames.getOrId(item)
                : ACGItemNames.getOrId(item) + " " + ACGVariants.displayName(item, variant, access()).getString();
        if (name.toLowerCase(Locale.ROOT).contains(q))
        {
            return true;
        }
        if (ACGItemCatalog.matches(item, q))
        {
            return true;
        }
        return variant != null && variant.toLowerCase(Locale.ROOT).contains(q);
    }

    private boolean isMarked(ACGListEntry entry)
    {
        return this.memberKeys.contains(entry.key());
    }

    private boolean parentMarked(Item item)
    {
        return this.memberKeys.contains(keyOf(item));
    }

    private String displayName(ACGListEntry entry)
    {
        if (entry.variant() == null)
        {
            return ACGItemNames.getOrId(entry.item());
        }
        return ACGItemNames.getOrId(entry.item()) + " · "
                + ACGVariants.displayName(entry.item(), entry.variant(), access()).getString();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gg)
    {
        // 26.4 起渲染入口叫 extractRenderState，只收 gg；
        // 26.3 及以前是 render(gg, mouseX, mouseY, partialTick)。
        // 鼠标坐标和 partialTick 都挪到 GuiGraphicsExtractor 上了。
        int mouseX = gg.mouseX();
        int mouseY = gg.mouseY();

        rebuildIfNeeded();

        int contentH = rowCount() * CELL;
        this.maxScroll = Math.max(0, contentH - GRID_H);
        this.scrollPx = Math.max(0, Math.min(this.maxScroll, this.scrollPx));

        gg.fill(0, 0, this.width, this.height, COLOR_SHADE);
        gg.fill(this.panelX, this.panelY, this.panelX + this.panelW, this.panelY + this.panelH, COLOR_PANEL);
        gg.fill(this.panelX, this.panelY, this.panelX + this.panelW, this.panelY + 2, COLOR_ACCENT);
        gg.fill(this.panelX, this.panelY + this.panelH - 1,
                this.panelX + this.panelW, this.panelY + this.panelH, COLOR_EDGE);

        String title = TITLE_TRADE;
        gg.text(this.font, title, this.panelX + PAD, this.panelY + 7, COLOR_ACCENT, false);

        int markedCount = 0;
        int topCount = 0;
        for (Row row : this.rows)
        {
            if (row.child)
            {
                continue;
            }
            // D2：计数只数顶层条目。以前用 rows.size()，展开变体后"共 N 项"会虚增。
            topCount++;
            if (isMarked(row.entry))
            {
                markedCount++;
            }
        }
        String counter = this.page == ACGItemCatalog.PAGE_OVERVIEW
                ? "共 " + topCount + " 项"
                : "本页 " + topCount + " 项 · 名单内 " + markedCount + " 项";
        gg.text(this.font, counter,
                this.panelX + this.panelW - PAD - this.font.width(counter), this.panelY + 7, COLOR_DIM, false);

        // 服务端提示（名单已达上限 / 读不到可卖表）：画在面板底部的内边距带里。
        // 不能画在标题下面 —— 那里 y=20..40 已经被搜索框占了，会叠字。
        String banner = bannerText();
        if (!banner.isEmpty())
        {
            gg.text(this.font, banner, this.panelX + PAD,
                    this.panelY + this.panelH - PAD + 2, COLOR_WARN, false);
        }

        // 搜索框底板（控件本身在 super.render 里画）
        int fx = this.panelX + PAD;
        int fy = this.panelY + 20;
        int fw = this.panelW - PAD * 2;
        gg.fill(fx, fy, fx + fw, fy + SEARCH_H, COLOR_FIELD);
        gg.fill(fx, fy, fx + fw, fy + 1, COLOR_EDGE);
        gg.fill(fx, fy + SEARCH_H - 1, fx + fw, fy + SEARCH_H, COLOR_EDGE);
        gg.fill(fx, fy, fx + 1, fy + SEARCH_H, COLOR_EDGE);
        gg.fill(fx + fw - 1, fy, fx + fw, fy + SEARCH_H, COLOR_EDGE);

        super.extractRenderState(gg);
        drawSearchText(gg);

        drawProfessionColumns(gg, mouseX, mouseY);

        gg.enableScissor(this.gridX, this.gridY, this.gridX + GRID_W, this.gridY + GRID_H);
        int hoverCell = -1;
        for (int i = 0; i < this.rows.size(); i++)
        {
            int col = i % COLS;
            int rowIndex = i / COLS;
            int cellX = this.gridX + col * CELL;
            int cellY = this.gridY + rowIndex * CELL - (int) this.scrollPx;
            if (cellY + CELL <= this.gridY || cellY >= this.gridY + GRID_H)
            {
                continue;
            }
            boolean hovered = mouseX >= cellX && mouseX < cellX + CELL
                    && mouseY >= cellY && mouseY < cellY + CELL;
            if (hovered)
            {
                hoverCell = i;
            }
            drawCell(gg, this.rows.get(i), cellX, cellY, hovered);
        }
        gg.disableScissor();

        if (this.rows.isEmpty())
        {
            String empty;
            if (!isCarrierForCurrentPage())
            {
                // 载体还是上一页的（或压根没读到）：数据正在路上。
                // 明说"载入中"，绝不冒充"这个职业没有可换的东西"。
                empty = "载入中…";
            }
            else if (!this.query.isEmpty())
            {
                empty = "没有匹配的物品";
            }
            else if (this.page == ACGItemCatalog.PAGE_OVERVIEW)
            {
                empty = "名单是空的";
            }
            else
            {
                empty = "这个职业暂时没有可换的东西";
            }
            gg.text(this.font, empty,
                    this.gridX + (GRID_W - this.font.width(empty)) / 2,
                    this.gridY + GRID_H / 2 - 4, COLOR_DIM, false);
        }

        drawScrollbar(gg);

        if (hoverCell >= 0)
        {
            gg.setComponentTooltipForNextFrame(this.font, tooltip(this.rows.get(hoverCell)), mouseX, mouseY);
        }
        else
        {
            int hoverProfession = professionIndexAt(mouseX, mouseY);
            if (hoverProfession != Integer.MIN_VALUE)
            {
                String label = hoverProfession == 0
                        ? "总览"
                        : ACGProfessions.shortLabel(ACGProfessions.keys().get(hoverProfession - 1));
                gg.setTooltipForNextFrame(this.font, Component.literal(label), mouseX, mouseY);
            }
        }
    }

    /**
     * 标题下面那行提示。
     * <p>
     * 两种情况必须明说，都不能静默：
     * <ul>
     *   <li>服务端把名单写满了 —— "未显示"不等于"未加入"（B6）；</li>
     *   <li>可卖变体表还没下发 —— 此时不列变体子行，要让玩家知道是数据没到，而不是村民不卖（B5/A3）。</li>
     * </ul>
     */
    private String bannerText()
    {
        if (this.poolMissing)
        {
            return "暂时读不到可卖变体数据，展开功能已停用（请稍后重试）";
        }
        return this.notice;
    }

    /** 总行数：按 8 列的网格算，多出来的空位也算进行高 */
    private int rowCount()
    {
        return (this.rows.size() + COLS - 1) / COLS;
    }

    /**
     * 格子图标的堆栈，按条目缓存。
     * <p>
     * 每帧、每个可见格都要一个堆。{@link ACGVariants#stackFor} 对附魔书/药水/炖菜那条分支
     * 每次都要做注册表查找 + 造组件，60 fps × 40 格就是每帧 40 次白干。
     * 堆内容只取决于 (物品, 变体)，所以按 {@link ACGListEntry#key()} 缓存即可。
     * <p>
     * 缓存上限 512 条：一页最多 27 个父行 + 展开的子行，正常远达不到；
     * 真超了就整体清空重来，避免长时间挂机后无限增长。
     */
    private ItemStack cachedStack(Row row)
    {
        String key = row.entry.key();
        ItemStack cached = this.stackCache.get(key);
        if (cached != null)
        {
            return cached;
        }
        if (this.stackCache.size() >= 512)
        {
            this.stackCache.clear();
        }
        ItemStack stack = ACGVariants.stackFor(row.item, row.variant, access());
        this.stackCache.put(key, stack);
        return stack;
    }

    private void drawCell(GuiGraphicsExtractor gg, Row row, int cellX, int cellY, boolean hovered)
    {
        boolean marked = isMarked(row.entry);
        boolean disabled = row.child && parentMarked(row.item);
        boolean effHovered = hovered && !disabled;

        if (marked)
        {
            gg.fill(cellX + 1, cellY + 1, cellX + CELL - 1, cellY + CELL - 1, COLOR_MARKED);
        }
        else if (effHovered)
        {
            gg.fill(cellX + 1, cellY + 1, cellX + CELL - 1, cellY + CELL - 1, COLOR_SLOT_HOVER);
        }
        else
        {
            gg.fill(cellX + 1, cellY + 1, cellX + CELL - 1, cellY + CELL - 1, COLOR_SLOT);
        }

        if (marked)
        {
            int c = disabled ? COLOR_DIM : COLOR_ACCENT;
            gg.fill(cellX + 1, cellY + 1, cellX + CELL - 1, cellY + 2, c);
            gg.fill(cellX + 1, cellY + CELL - 2, cellX + CELL - 1, cellY + CELL - 1, c);
            gg.fill(cellX + 1, cellY + 1, cellX + 2, cellY + CELL - 1, c);
            gg.fill(cellX + CELL - 2, cellY + 1, cellX + CELL - 1, cellY + CELL - 1, c);
        }

        // 图标一律居中；变体的具体信息全部放到悬停提示里，格子里不再写任何小字
        int iconX = cellX + (CELL - ICON) / 2;
        int iconY = cellY + (CELL - ICON) / 2;
        ItemStack stack = cachedStack(row);
        gg.item(stack, iconX, iconY);
        gg.itemDecorations(this.font, stack, iconX, iconY);

        // 有变体可展开：右上角小三角，展开时朝下、收起时朝右
        if (!row.child && row.expandable)
        {
            int bx = cellX + CELL - 8;
            int by = cellY + 3;
            int c = row.open ? COLOR_ACCENT : COLOR_TEXT;
            gg.fill(bx, by + 1, bx + 5, by + 2, c);
            if (row.open)
            {
                gg.fill(bx, by + 2, bx + 5, by + 3, c);
            }
            else
            {
                gg.fill(bx + 1, by, bx + 2, by + 5, c);
            }
        }
    }

    private void drawScrollbar(GuiGraphicsExtractor gg)
    {
        int top = this.gridY;
        int bottom = this.gridY + GRID_H;
        gg.fill(this.scrollX, top, this.scrollX + SCROLL_W, bottom, 0x30FFFFFF);
        if (this.maxScroll <= 0)
        {
            return;
        }
        int thumbH = Math.max(16, (int) (GRID_H * GRID_H / (GRID_H + this.maxScroll)));
        int travel = GRID_H - thumbH;
        int thumbY = top + (int) (travel * (this.scrollPx / this.maxScroll));
        gg.fill(this.scrollX, thumbY, this.scrollX + SCROLL_W, thumbY + thumbH, COLOR_ACCENT);
    }

    /**
     * 每列最多能放几个按钮 —— 由几何反推，保证永不溢出。
     * <p>
     * {@code n} 个按钮占 {@code n*BTN_H_MIN + (n-1)*BTN_GAP} 高，必须 &lt;= {@link #GRID_H}。
     * 按 {@link #BTN_H_MIN} = 12、{@link #BTN_GAP} = 2、{@link #GRID_H} = 144 算是 10 个，
     * 即最多 20 个按钮（原版 13 职业 + 总览 = 14，够用且留有余量）。
     */
    private static int maxPerColumn()
    {
        return Math.max(1, (GRID_H + BTN_GAP) / (BTN_H_MIN + BTN_GAP));
    }

    /**
     * 每列放几个按钮。
     * <p>
     * D4：以前写死 {@code BTN_PER_COLUMN = 7}（两列共 14 个位置），
     * 职业多于 13 个时后面的按钮会从网格底部溢出、和下一行叠在一起。
     * 现在按实际数量平分两列（{@code ceil(total/2)}），并夹在 {@link #maxPerColumn()} 以内，
     * 按钮高度由 {@link #btnHeight()} 均分，因此既不重叠也不溢出网格。
     */
    private int btnPerColumn()
    {
        int total = ACGProfessions.keys().size() + 1;
        int perColumn = (total + 1) / 2;
        return Math.max(1, Math.min(maxPerColumn(), perColumn));
    }

    /**
     * 按钮高度：按实际每列个数把网格高度均分，夹在 [{@link #BTN_H_MIN}, {@link #BTN_H}] 之间。
     * <p>
     * 因为 {@link #btnPerColumn()} 已经保证 {@code n*BTN_H_MIN + (n-1)*BTN_GAP <= GRID_H}，
     * 所以这里取到的值一定让整列装得下 —— 不会溢出，也就不会重叠。
     */
    private int btnHeight()
    {
        int perColumn = btnPerColumn();
        int available = GRID_H - (perColumn - 1) * BTN_GAP;
        return Math.max(BTN_H_MIN, Math.min(BTN_H, available / perColumn));
    }

    private void drawProfessionColumns(GuiGraphicsExtractor gg, int mouseX, int mouseY)
    {
        List<ResourceKey<VillagerProfession>> professions = ACGProfessions.keys();
        int total = professions.size() + 1;
        int perColumn = btnPerColumn();
        int btnH = btnHeight();
        for (int i = 0; i < total; i++)
        {
            boolean overview = i == 0;
            int column = i / perColumn;
            if (column > 1)
            {
                // 两列都满了（职业数超过 2 × perColumn）：不再画，避免画到网格外面
                break;
            }
            int rowIndex = i % perColumn;
            int x = column == 0 ? this.leftX : this.rightX;
            int y = this.gridY + rowIndex * (btnH + BTN_GAP);
            int pageId = overview ? ACGItemCatalog.PAGE_OVERVIEW : i - 1;
            boolean active = this.page == pageId;
            boolean hovered = mouseX >= x && mouseX < x + this.btnW && mouseY >= y && mouseY < y + btnH;

            int bg = active ? COLOR_MARKED : (hovered ? COLOR_SLOT_HOVER : COLOR_SLOT);
            gg.fill(x, y, x + this.btnW, y + btnH, bg);
            int edge = active ? COLOR_ACCENT : COLOR_EDGE;
            gg.fill(x, y, x + this.btnW, y + 1, edge);
            gg.fill(x, y + btnH - 1, x + this.btnW, y + btnH, edge);
            gg.fill(x, y, x + 1, y + btnH, edge);
            gg.fill(x + this.btnW - 1, y, x + this.btnW, y + btnH, edge);

            Item icon = overview ? Items.CHEST : iconFor(professions.get(i - 1));
            String name = overview ? "总览" : ACGProfessions.shortLabel(professions.get(i - 1));
            if (this.btnW >= BTN_W_WIDE && btnH >= 18)
            {
                gg.item(new ItemStack(icon), x + 1, y + (btnH - ICON) / 2);
                name = this.font.plainSubstrByWidth(name, this.btnW - 22);
                gg.text(this.font, name, x + 19, y + (btnH - 8) / 2,
                        active ? COLOR_ACCENT : COLOR_TEXT, false);
            }
            else
            {
                // 窄屏 / 按钮被压扁时只留图标，名字在悬浮提示里
                gg.item(new ItemStack(icon), x + (this.btnW - ICON) / 2, y + (btnH - ICON) / 2);
            }
        }
    }

    /** 职业 → 工作站点方块，一眼就能对上村民的工作台 */
    private Item iconFor(ResourceKey<VillagerProfession> key)
    {
        String path = key.identifier().getPath();
        return switch (path)
        {
            case "farmer" -> Items.COMPOSTER;
            case "fisherman" -> Items.BARREL;
            case "shepherd" -> Items.LOOM;
            case "fletcher" -> Items.FLETCHING_TABLE;
            case "librarian" -> Items.LECTERN;
            case "cartographer" -> Items.CARTOGRAPHY_TABLE;
            case "cleric" -> Items.BREWING_STAND;
            case "armorer" -> Items.BLAST_FURNACE;
            case "weaponsmith" -> Items.GRINDSTONE;
            case "toolsmith" -> Items.SMITHING_TABLE;
            case "butcher" -> Items.SMOKER;
            case "leatherworker" -> Items.CAULDRON;
            case "mason" -> Items.STONECUTTER;
            default -> Items.EMERALD;
        };
    }

    private List<Component> tooltip(Row row)
    {
        List<Component> tip = new ArrayList<>();
        tip.add(Component.literal(displayName(row.entry))
                .withStyle(row.child || row.variant != null ? ChatFormatting.AQUA : ChatFormatting.WHITE));
        if (row.variant != null)
        {
            String summary = ACGVariants.variantInfo(row.item, row.variant, access());
            if (!summary.isEmpty())
            {
                tip.add(Component.literal(summary).withStyle(ChatFormatting.GRAY));
            }
        }
        if (row.variant == null)
        {
            tip.add(Component.literal(row.entry.itemId()).withStyle(ChatFormatting.DARK_GRAY));
        }
        if (row.expandable)
        {
            // variantCount 现在就是实际能展开的条数（构建行时算好的），不再退回全量，
            // 否则会出现"提示 128 种、点开只有 119 条"的自相矛盾
            int total = row.variantCount;
            tip.add(Component.literal("含 " + total + " 种变体 · 右键展开")
                    .withStyle(ChatFormatting.GRAY));
        }
        boolean disabled = row.child && parentMarked(row.item);
        if (disabled)
        {
            tip.add(Component.literal("整类已在名单中，变体不用单独设置").withStyle(ChatFormatting.GRAY));
        }
        else if (isMarked(row.entry))
        {
            tip.add(Component.literal("已在名单中 · 点击移出").withStyle(ChatFormatting.RED));
        }
        else if (this.truncated)
        {
            // B6：服务端把名单写满了，"这里没高亮"不再等于"不在名单里"。
            // 直接说"不在名单中"会把已存在的条目骗成未加入（用户点了反而变成移除）。
            tip.add(Component.literal("名单已达上限，无法确认是否已在名单中").withStyle(ChatFormatting.GOLD));
        }
        else
        {
            tip.add(Component.literal("不在名单中 · 点击加入").withStyle(ChatFormatting.GREEN));
        }
        return tip;
    }

    private int professionIndexAt(double mx, double my)
    {
        boolean inLeft = mx >= this.leftX && mx < this.leftX + this.btnW;
        boolean inRight = mx >= this.rightX && mx < this.rightX + this.btnW;
        if (!inLeft && !inRight)
        {
            return Integer.MIN_VALUE;
        }
        int perColumn = btnPerColumn();
        int btnH = btnHeight();
        int columnHeight = perColumn * btnH + (perColumn - 1) * BTN_GAP;
        if (my < this.gridY || my >= this.gridY + columnHeight)
        {
            return Integer.MIN_VALUE;
        }
        int column = inRight ? 1 : 0;
        int rowIndex = (int) ((my - this.gridY) / (btnH + BTN_GAP));
        int index = column * perColumn + rowIndex;
        // 越界判定必须是 <，不是 <=：以前写 index <= size() 会多放过一个不存在的按钮
        return index >= 0 && index < ACGProfessions.keys().size() + 1 ? index : Integer.MIN_VALUE;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick)
    {
        if (super.mouseClicked(event, doubleClick))
        {
            return true;
        }
        double mx = event.x();
        double my = event.y();

        // 滚动条
        if (mx >= this.scrollX - 2 && mx <= this.scrollX + SCROLL_W + 2
                && my >= this.gridY && my <= this.gridY + GRID_H)
        {
            if (this.maxScroll > 0)
            {
                this.draggingBar = true;
                this.setDragging(true);
                int thumbH = Math.max(16, (int) (GRID_H * GRID_H / (GRID_H + this.maxScroll)));
                this.grabOffset = thumbH / 2.0;
                dragBar(my);
            }
            return true;
        }

        // 职业按钮
        int professionIndex = professionIndexAt(mx, my);
        if (professionIndex != Integer.MIN_VALUE)
        {
            int target = professionIndex == 0 ? ACGItemCatalog.PAGE_OVERVIEW : professionIndex - 1;
            if (this.page != target)
            {
                this.page = target;
                this.scrollPx = 0;
                // 目标页的载体要等服务端下一个菜单包才会到。这段时间标记成"载入中"：
                // 既不拿上一页的内容冒充这一页，也不画空态。
                this.pagePending = true;
                this.pagePendingAt = System.currentTimeMillis();
                send(ACGItemCatalog.pagePayload(target));
                invalidate();
            }
            return true;
        }

        // 物品格
        if (mx >= this.gridX && mx < this.gridX + GRID_W && my >= this.gridY && my < this.gridY + GRID_H)
        {
            if (this.pagePending && System.currentTimeMillis() - this.pagePendingAt < PAGE_PENDING_TIMEOUT_MS)
            {
                // 这一帧画的是上一页的行，下标不属于当前页 —— 点了会加错东西。
                // 超过容忍上限就不再拦：数据真没来也不能让整个网格变成点不动。
                return true;
            }
            int col = (int) ((mx - this.gridX) / CELL);
            int gridRow = (int) Math.floor((my - this.gridY + this.scrollPx) / CELL);
            int index = gridRow * COLS + col;
            if (index < 0 || index >= this.rows.size())
            {
                return false;
            }
            Row row = this.rows.get(index);
            // 26.4 的鼠标键号与 1.21.11 完全不同，不能写死 0/1：
            //   1.21.11：MOUSE_BUTTON_LEFT = 0，MOUSE_BUTTON_RIGHT = 1
            //   26.4  ：MOUSE_BUTTON_LEFT = 1，MOUSE_BUTTON_RIGHT = 3（MOUSE_BUTTON_MIDDLE = 2）
            // 照抄 1.21.11 的 "== 1 是右键" 会让右键被当成左键、左键直接落到默认分支。
            // 用 26.4 提供的语义判断，就不再依赖版本间的数字约定。
            if (event.isRightMouse())
            {
                if (row.expandable)
                {
                    String key = keyOf(row.item);
                    if (!this.expanded.remove(key))
                    {
                        this.expanded.add(key);
                    }
                    // 展开集合变了：版本号自增 + 强制重算，不再依赖"每帧 join 一遍再比较"
                    this.expandedVersion++;
                    invalidate();
                    return true;
                }
                return false;
            }
            if (!event.isLeftMouse())
            {
                return false;
            }
            if (row.child && parentMarked(row.item))
            {
                return true;
            }
            if (row.variant != null)
            {
                // A3：发的是「服务端可卖变体表里的下标」，不是客户端自算的位置。
                // 服务端拿同一张表取回身份 —— 两端只有一份列表，因此不可能点 A 加成 B。
                send(ACGItemCatalog.variantPayload(row.globalIndex, row.variantIndex));
            }
            else
            {
                send(row.globalIndex);
            }
            return true;
        }
        return false;
    }

    /** 搜索框里的文字自己画：垂直居中、左右留内边距、超长时从左侧滚动 */
    private void drawSearchText(GuiGraphicsExtractor gg)
    {
        EditBox box = this.searchField;
        if (box == null)
        {
            return;
        }
        int fx = this.panelX + PAD;
        int fy = this.panelY + 20;
        int fw = this.panelW - PAD * 2;
        int inner = fw - 10;
        String value = box.getValue();
        String shown = value;
        if (this.font.width(shown) > inner)
        {
            while (!shown.isEmpty() && this.font.width(shown) > inner)
            {
                shown = shown.substring(1);
            }
        }
        int textY = fy + (SEARCH_H - 8) / 2;
        if (shown.isEmpty())
        {
            gg.text(this.font, "输入中文名或物品 ID", fx + 5, textY, COLOR_DIM, false);
        }
        else
        {
            gg.text(this.font, shown, fx + 5, textY, COLOR_TEXT, false);
        }
        // 光标
        if (box.isFocused() && (System.currentTimeMillis() / 500L) % 2L == 0L)
        {
            int caretX = fx + 5 + this.font.width(shown);
            int limit = fx + fw - 5;
            if (caretX > limit)
            {
                caretX = limit;
            }
            gg.fill(caretX, textY - 1, caretX + 1, textY + 9, COLOR_ACCENT);
        }
    }

    private void send(int payload)
    {
        Minecraft mc = this.minecraft;
        if (mc != null && mc.gameMode != null && this.menu != null)
        {
            mc.gameMode.handleInventoryButtonClick(this.menu.containerId, payload);
        }
    }

    private void dragBar(double my)
    {
        int thumbH = Math.max(16, (int) (GRID_H * GRID_H / (GRID_H + this.maxScroll)));
        double travel = GRID_H - thumbH;
        if (travel <= 0)
        {
            return;
        }
        double ratio = (my - this.gridY - this.grabOffset) / travel;
        ratio = Math.max(0, Math.min(1, ratio));
        this.scrollPx = ratio * this.maxScroll;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY)
    {
        if (this.draggingBar)
        {
            dragBar(event.y());
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event)
    {
        if (this.draggingBar)
        {
            this.draggingBar = false;
            this.setDragging(false);
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY)
    {
        if (this.maxScroll > 0 && scrollY != 0)
        {
            this.scrollPx = Math.max(0, Math.min(this.maxScroll, this.scrollPx - scrollY * CELL));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event)
    {
        // Esc 两段式：有关键词时先清空并保持光标，已经空了才真的关闭
        if (event.isEscape() && this.searchField != null && !this.searchField.getValue().isEmpty())
        {
            this.searchField.setValue("");
            this.query = "";
            this.scrollPx = 0.0;
            this.setFocused(this.searchField);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean shouldCloseOnEsc()
    {
        return true;
    }

    @Override
    public void onClose()
    {
        Minecraft mc = this.minecraft;
        if (mc != null && mc.player != null)
        {
            mc.player.closeContainer();
        }
        super.onClose();
    }

    @Override
    public boolean isPauseScreen()
    {
        return false;
    }
}
