package com.acg.carpet.fakeplayer.action;

import carpet.patches.EntityPlayerMPFake;
import com.acg.carpet.fakeplayer.ACGItemLists;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

import java.util.HashSet;
import java.util.Set;

/**
 * 持续与村民交易全局 tradelist 名单中的物品：
 * 在假人打开的村民交易界面（MerchantMenu）中，按「出售结果」匹配名单中任意物品的交易项，
 * 每 tick 自动：选中该交易项 → 用原版 MerchantMenu.tryMoveItems 从背包自动填充支付槽 →
 * 点击结果槽完成交易（MerchantResultSlot.onTake 结算）→ 产物丢出。
 * 单个 tick 内循环交易多次，直到背包支付物不足或该交易项卖光。
 *
 * 产物（交易换来的物品）直接丢出；支付物（用来交易的物品）只从背包移入支付槽，绝不丢弃。
 * 名单实时读取（运行中 /tradelist add/remove 立即生效）；名单由命令层保证启动时非空。
 * <p>
 * 这个村民换完了（换满 {@link #MAX_TRADE_ITEMS} 项、或者已经没有换得动的交易项）就
 * <strong>立即关闭交易界面</strong>，不再挂着空界面等超时。
 */
public class ACGTradeItemAction extends ACGPlayerAction
{
    /** 交易菜单的槽位布局 */
    private static final int PAYMENT1_SLOT = 0;
    private static final int PAYMENT2_SLOT = 1;
    private static final int RESULT_SLOT = 2;

    /**
     * 单个 tick 内最多完成多少次交易。
     * <p>
     * 假人坐矿车经过一排村民时，交易界面可能每 tick 就换成下一个村民，
     * 所以必须在一个 tick 内把这个村民能换的全换完，否则剩下的条目再也没机会。
     * <p>
     * 上限同时兼作 MSPT 保险：一个村民最多就几条交易项、每项卖光十几次，
     * 128 足够换完一个村民，又不会让单个 tick 卡太久。
     */
    private static final int MAX_TRADES_PER_TICK = 128;

    /**
     * 一个村民最多处理几个交易项，够了就停手。
     * <p>
     * 按「项」计数，不按次数：某一项交易到卖光（比如用掉 16 次）仍然只算 1 项。
     * 限制的原因是假人多、交易量大时逐个村民全榨干会造成明显卡顿（MSPT 飙升）。
     */
    private static final int MAX_TRADE_ITEMS = 4;

    /**
     * @param fakePlayer 假人
     */
    public ACGTradeItemAction(EntityPlayerMPFake fakePlayer)
    {
        super(fakePlayer);
    }

    /**
     * 当前这个村民已经处理过几个交易项。
     *
     * <p>必须跨 tick 累计：{@code doTrade()} 每个 tick 都会被调一次，
     * 如果只在方法内部计数，每个 tick 都能重新换 4 项，限制等于没有。</p>
     */
    private int itemsDoneForThisVillager;
    /**
     * 上面那个计数属于哪个村民。
     *
     * <p>用村民的 {@link MerchantOffers} <strong>对象身份</strong>判断，而不是菜单实例：
     * 假人用 {@code /player <名> use continuous}（或 {@code use interval 1}）持续开同一个村民时，
     * 每个 tick 都会 {@code new MerchantMenu}，但 {@code MerchantMenu.getOffers()} 直接返回
     * 村民自己的 offers 字段（已反编译确认），同一个村民始终是同一个对象。
     * 若按菜单实例判断，每 tick 都会被当成"换了村民"而清零，4 项上限形同虚设。</p>
     */
    private MerchantOffers itemsDoneOffers;
    /**
     * 上次交易结束后，该村民所有交易项的 {@code uses} 总和。
     *
     * <p>用来检测村民是否补货：补货走 {@code MerchantOffer.resetUses()}，把每项
     * uses 归零，总和必然变小。这时应当重新给这个村民 4 项额度 ——
     * 4 项限制是防卡顿的节流，不是把这个村民永久封死。</p>
     */
    private int itemsDoneUsesTotal;

    @Override
    public void tick()
    {
        this.doTrade();
    }

    /**
     * 界面刚打开时立刻跑一遍。
     *
     * <p>这是解决「矿车一个 tick 跨过多个村民」的关键：中间那些村民的界面在同一 tick 内
     * 就被后来的覆盖了，只靠 tick 永远等不到它们。挂在 openMenu 上则每个村民都跑得到。</p>
     */
    @Override
    public void onMenuOpened()
    {
        this.doTrade();
    }

    /** 实际交易逻辑：把当前打开的这个村民能换的全换完，换完就立即关界面。 */
    private void doTrade()
    {
        EntityPlayerMPFake player = this.getFakePlayer();
        if (!(player.containerMenu instanceof MerchantMenu menu))
        {
            return; // 假人未打开交易界面
        }

        // ① 距离检查：直接用原版的 stillValid（玩家眼睛到村民碰撞箱，约 7 格）。
        // 假人停着不动时原版不会主动关界面，所以这里每 tick 主动查一次。
        if (!menu.stillValid(player))
        {
            this.closeMenu(player);
            return;
        }

        MerchantOffers offers = menu.getOffers();
        if (offers == null || offers.isEmpty())
        {
            // 没有交易项：没得换，直接关
            this.closeMenu(player);
            return;
        }

        // 换村民了（不同村民的 offers 是不同对象）：已处理项数清零重新计算。
        // 这里不能按菜单实例判断 —— use continuous 下每个 tick 都是新菜单，
        // 但同一个村民的 offers 始终是同一个对象。
        if (this.itemsDoneOffers != offers)
        {
            this.itemsDoneOffers = offers;
            this.itemsDoneForThisVillager = 0;
            this.itemsDoneUsesTotal = 0;
        }

        // 这个村民已经换满 MAX_TRADE_ITEMS 项。
        // 先看村民有没有补货 —— 补货会把每项 uses 归零，总和随之变小。
        // 补货了就重新给 4 项额度；没补货才关界面停手。
        if (this.itemsDoneForThisVillager >= MAX_TRADE_ITEMS)
        {
            int usesNow = this.offersUsesTotal(offers);
            if (usesNow < this.itemsDoneUsesTotal)
            {
                // 村民补货了：重新计数，这个村民可以再换 4 项
                this.itemsDoneForThisVillager = 0;
                this.itemsDoneUsesTotal = usesNow;
            }
            else
            {
                // 没补货：换满了就停手（use continuous 会反复重开界面，靠这里挡住）
                this.recoverPaymentItemsToInventory(player, menu);
                this.closeMenu(player);
                return;
            }
        }

        // 单 tick 内把这一个村民「能换的全换完」，而不是只处理一种物品。
        // 假人常坐矿车快速经过一排村民，交易界面每 tick 都可能换成下一个村民；
        // 若一个 tick 只榨干一种物品，走过的那个村民剩下的条目就永远换不到了。
        int budget = MAX_TRADES_PER_TICK;
        Set<Integer> failed = new HashSet<>();
        // 注意：这里用字段 itemsDoneForThisVillager 跨 tick 累计，不能用局部变量，
        // 否则每个 tick 都能重新换满 4 项，限制形同虚设。
        while (budget > 0 && this.itemsDoneForThisVillager < MAX_TRADE_ITEMS)
        {
            // 每轮重新挑：上一轮的 offer 可能已卖光，需要换成下一个能换的
            int index = this.findOfferIndex(offers, failed);
            if (index < 0)
                break; // 没有付得起且结果匹配的交易项了

            int traded = this.tradeOfferUntilDone(player, menu, offers, index, budget);
            if (traded == 0)
            {
                // 这一项这个 tick 换不动（可能支付槽被占），标记后换下一项试试
                failed.add(index);
                if (failed.size() >= offers.size())
                    break;
                continue;
            }
            // 累计到字段上（跨 tick 生效），一项内换多少次都只算 1 项
            this.itemsDoneForThisVillager++;
            budget -= traded;
        }

        // 关界面之前先把支付槽剩余的支付物退回背包（防止交易受限后锁在槽里）
        this.recoverPaymentItemsToInventory(player, menu);

        // 记录本轮交易后的 uses 总和，供下一轮判断村民是否补货
        this.itemsDoneUsesTotal = this.offersUsesTotal(offers);

        // ② 关界面判定（交易完立即关，不再挂一分钟等超时）：
        //    a) 已换满 MAX_TRADE_ITEMS 项 —— 这个村民到量了；
        //    b) budget > 0 —— 预算没用完，说明循环不是因为预算耗尽才停的，
        //       而是已经找不到能换的交易项了（名单不匹配 / 全卖光 / 付不起）。
        // 反过来 budget <= 0 时绝不能关：单 tick 预算用完，下个 tick 可能还有能换的。
        boolean itemsFull = this.itemsDoneForThisVillager >= MAX_TRADE_ITEMS;
        if (itemsFull || budget > 0)
        {
            this.closeMenu(player);
        }
    }

    /**
     * 该村民所有交易项已使用次数之和。
     *
     * <p>村民补货会走 {@code MerchantOffer.resetUses()} 把每项归零，总和随之变小 ——
     * 用它当补货信号，比看"卖光的项数"可靠：只换了 4 项、一项都没卖光时，
     * 卖光项数不变，但 uses 总和仍然会从正数掉到 0。</p>
     */
    private int offersUsesTotal(MerchantOffers offers)
    {
        int total = 0;
        for (int i = 0; i < offers.size(); i++)
        {
            total += offers.get(i).getUses();
        }
        return total;
    }

    /**
     * 关闭交易界面。
     * <p>
     * 用 {@code closeContainer()} 而不是直接清空 containerMenu：它会走正常关闭流程
     * （{@code removed()}），把交易槽里残留的支付物退回背包，避免物品卡在村民交易栏。
     * <p>
     * <strong>这里刻意不清 {@code itemsDoneOffers} / {@code itemsDoneForThisVillager}。</strong>
     * 假人用 {@code use continuous} 时，关掉的界面下一个 tick 就会被重新打开；
     * 若在这里清零，等于每 tick 重新发 4 项额度，上限彻底失效。
     * 计数只在 {@code doTrade} 里检测到"换成另一个村民"时才归零。
     */
    private void closeMenu(EntityPlayerMPFake player)
    {
        player.closeContainer();
    }

    /**
     * 把指定的交易项交易到「卖光」或「背包付不起」为止。
     *
     * @return 本项实际完成的交易次数；0 表示一次都没换成（付不起）
     */
    private int tradeOfferUntilDone(EntityPlayerMPFake player, MerchantMenu menu, MerchantOffers offers,
                                    int index, int budget)
    {
        int traded = 0;
        for (int i = 0; i < budget; i++)
        {
            MerchantOffer offer = offers.get(index);
            if (offer.isOutOfStock())
                break; // 卖光

            Slot resultSlot = menu.getSlot(RESULT_SLOT);
            // 结果槽已有产物：取走并丢出（clicked 会触发 MerchantResultSlot 结算）
            if (resultSlot.hasItem())
            {
                this.takeResultAndDrop(player, menu);
                traded++;
                continue;
            }

            // 选中该交易项 + 原版填充支付物：
            // tryMoveItems 先清空支付槽（移回背包），再按 ItemCost 从背包自动填充
            menu.setSelectionHint(index);
            menu.tryMoveItems(index);

            // 产物槽没出现产物 = 支付物不足，这个交易项到头了
            if (!menu.getSlot(RESULT_SLOT).hasItem())
                break;
        }
        return traded;
    }

    /**
     * 把两个支付槽剩余的支付物移回背包。
     * 背包放不下时从交易栏扔出来（落到地上），绝不留在村民交易栏里。
     */
    private void recoverPaymentItemsToInventory(EntityPlayerMPFake player, MerchantMenu menu)
    {
        // 支付槽剩余物品：取出 → 塞背包 → 失败从交易栏扔出
        for (int slotIndex = PAYMENT1_SLOT; slotIndex <= PAYMENT2_SLOT; slotIndex++)
        {
            Slot slot = menu.getSlot(slotIndex);
            ItemStack stack = slot.getItem();
            if (stack.isEmpty())
                continue;
            slot.set(ItemStack.EMPTY); // 先从槽位取出
            if (!player.getInventory().add(stack))
            {
                // 背包满了放不下 → 扔到地上，绝不留在村民交易栏
                player.drop(stack, false, net.minecraft.util.Prediction.SERVER_ONLY);
            }
        }
        // 光标上若还有遗留 → 尝试放进背包，放不下则扔出（不留在交易栏）
        if (!menu.getCarried().isEmpty())
        {
            ItemStack carried = menu.getCarried();
            if (!player.getInventory().add(carried))
            {
                player.drop(carried, false, net.minecraft.util.Prediction.SERVER_ONLY);
            }
            menu.setCarried(ItemStack.EMPTY);
        }
    }

    /** 取走结果槽产物并丢出（交易换来的物品丢弃；clicked 同时完成支付结算） */
    private void takeResultAndDrop(EntityPlayerMPFake player, MerchantMenu menu)
    {
        menu.clicked(RESULT_SLOT, 0, ContainerInput.PICKUP, player);
        ItemStack carried = menu.getCarried();
        if (!carried.isEmpty())
        {
            player.drop(carried, false, net.minecraft.util.Prediction.SERVER_ONLY);
            menu.setCarried(ItemStack.EMPTY);
        }
    }

    /**
     * 在交易列表中查找出售结果匹配名单、且「背包付得起」的交易项。
     *
     * @param exclude 已经试过且换来 0 次的交易项（避免同一 tick 反复试同一个付不起的项）
     * @return 交易项下标；{@code -1} 表示没有可换的了
     */
    private int findOfferIndex(MerchantOffers offers, Set<Integer> exclude)
    {
        for (int i = 0; i < offers.size(); i++)
        {
            if (exclude.contains(i))
                continue;
            MerchantOffer offer = offers.get(i);
            if (offer.isOutOfStock())
                continue;
            ItemStack result = offer.getResult();
            if (result.isEmpty())
                continue;
            // 按条目匹配（整类或精确变体），tradelist 里的变体条目才能生效
            if (!ACGItemLists.shouldTrade(result))
                continue;
            if (this.canAfford(offer))
                return i; // 付得起才值得换
        }
        return -1;
    }

    /** 背包（0~35 槽，快捷栏+主物品栏）是否凑得齐该交易所需支付物 */
    private boolean canAfford(MerchantOffer offer)
    {
        EntityPlayerMPFake player = this.getFakePlayer();
        ItemCost costA = offer.getItemCostA();
        // Preserve the original component predicate, but match the price used by satisfiedBy().
        int requiredA = offer.getCostA().getCount();
        ItemCost costB = offer.getItemCostB().orElse(null);
        int countA = 0;
        int countB = 0;
        for (int i = 0; i < 36; i++)
        {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.isEmpty())
                continue;
            if (costA != null && costA.test(stack))
                countA += stack.getCount();
            if (costB != null && costB.test(stack))
                countB += stack.getCount();
            if (countA >= requiredA
                    && (costB == null || countB >= costB.count()))
                return true;
        }
        return false;
    }

    @Override
    public boolean isDone()
    {
        return false;
    }
}
