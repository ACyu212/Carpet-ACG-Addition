package com.acg.carpet;

import carpet.api.settings.Rule;
import carpet.api.settings.RuleCategory;

public class CarpetACGAdditionSettings
{
    /**
     * 更严苛的秒破玻璃：仅在手持效率 5 的钻石斧或下界合金斧，且有急迫 2 状态的情况下，
     * 秒破玻璃（任意颜色玻璃/玻璃板/遮光玻璃）。
     * 不满足条件的破坏保持原版速度。
     * 挖玻璃时会自动把快捷栏里的效率 5 斧切到手上，适配 Tweakeroo 的自动切换工具。
     */
    @Rule(categories = {RuleCategory.SURVIVAL, RuleCategory.FEATURE, "acg"})
    public static boolean stricterInstantGlassBreaking = false;

    /**
     * 假人交易命令的可用范围：{@code /player <假人> tradeitem}。
     *
     * <p>取值语义与 Carpet 自带的 {@code commandPlayer} 一致，由
     * {@code carpet.utils.CommandHelper.canUseCommand} 判定：</p>
     *
     * <ul>
     *   <li>{@code false} — 命令对所有人不存在（默认）</li>
     *   <li>{@code true} — 所有人可用</li>
     *   <li>{@code ops} — 只有 OP 可用（等价于 2）</li>
     *   <li>{@code 0} — 所有人可用（和 true 等价）</li>
     *   <li>{@code 1} — 权限 1 及以上</li>
     *   <li>{@code 2} — 权限 2 及以上（OP 默认档）</li>
     *   <li>{@code 3} — 权限 3 及以上</li>
     *   <li>{@code 4} — 权限 4（服主）</li>
     * </ul>
     *
     * <p>权限不足或设成 {@code false} 时，{@code tradeitem} 不显示、不补全、不可执行；
     * 父命令 {@code /player} 仍按 Carpet 自己的 {@code commandPlayer} 判断，本规则不干预。</p>
     */
    @Rule(categories = {RuleCategory.COMMAND, "acg"},
            options = {"true", "false", "ops", "0", "1", "2", "3", "4"})
    public static String playerTrade = "false";

    /**
     * 根命令 {@code /tradelist}（交易名单界面）的可用范围。
     *
     * <p>取值语义同 {@link #playerTrade}，由 {@code CommandHelper.canUseCommand} 判定。
     * 默认 {@code false}：命令对所有人不存在。设成 {@code true} 或 {@code 0} 时所有玩家都能打开界面
     * 维护各自的全局名单；{@code ops} / {@code 1}~{@code 4} 则按权限等级放行。</p>
     */
    @Rule(categories = {RuleCategory.COMMAND, "acg"},
            options = {"true", "false", "ops", "0", "1", "2", "3", "4"})
    public static String listCommands = "false";

    /**
     * 假人的独立区块加载与模拟半径：{@code /player <假人> load <0～31>}。
     *
     * <p>取值语义同 {@link #playerTrade}，由 {@code CommandHelper.canUseCommand} 判定，
     * 默认 {@code false}（命令不显示、不补全、不可执行）。</p>
     *
     * <p><b>{@code 0} 不是关闭。</b>{@code 0} 是合法的半径，表示只强加载脚下那一格区块；
     * 关闭这个功能只能把规则设成 {@code false}。规则变成 {@code false} 时，
     * 已经设过的自定义半径会被清掉，假人恢复跟随原版视距。</p>
     */
    @Rule(categories = {RuleCategory.FEATURE, RuleCategory.COMMAND, "acg"},
            options = {"true", "false", "ops", "0", "1", "2", "3", "4"})
    public static String fakePlayerLoad = "false";

    /**
     * 世吞警告的总开关。
     *
     * <p>关闭时 {@code /WorldEater} 和 {@code /WorldEaterQQ} 一起隐藏（不显示、不补全、不可执行），
     * 暂停排水机监控和 QQ 推送，保留监控数据和 QQ 绑定，
     * 重新打开后继续按原来的秒数和 QQ 配置工作，不会被改写。</p>
     *
     * <p>这个开关只支持 {@code true} / {@code false}。开启后
     * 所有人都能看故障和帮助，Learn、List、Clear 仍需管理员权限。{@code /WorldEaterQQ} 按
     * {@link #worldEaterQQ} 自己的权限配置判断。</p>
     */
    @Rule(categories = {RuleCategory.FEATURE, RuleCategory.COMMAND, "acg"})
    public static boolean worldEater = false;

    /**
     * 排水机监控点停止移动的超时时间（秒），仅在 {@link #worldEater} 开启时生效。
     *
     * <p>通过 {@code /WorldEater Learn} 学习作业区内随排水机移动的黏性活塞。
     * 落后并停滞时可提前报警。停稳超时后区分已知车站和未知位置，每趟只提醒一次。</p>
     */
    @Rule(categories = {RuleCategory.FEATURE, "acg"}, options = {"5", "10", "15", "20", "30", "60", "120"})
    public static int worldEaterStuckSeconds = 60;

    /**
     * 世吞警告推送到 QQ 的可用范围（走 Qmsg 酱）。
     *
     * <p><b>这里没有 key，也没有群号。</b>它们存在
     * {@code 存档目录/carpetacg-qmsg.json}，只能用 {@code /WorldEaterQQ Bind} 写。
     * 原因：Carpet 的 {@code /carpet} 会把规则值原样打出来，String 规则没有遮挡的办法。</p>
     *
     * <p>取值语义与 {@link #playerTrade} 相同，默认 {@code ops}：只有管理员能绑定和改配置，
     * 普通玩家碰不到 key。</p>
     *
     * <p>这个规则独立于总开关：{@code false} 时只停用 QQ 这条线（命令隐藏、推送停掉），
     * 游戏内广播照旧；总开关 {@link #worldEater} 关闭时两条命令和推送一起停。
     * 两者都不改写对方的值。</p>
     *
     * <p><b>坐标会自动做末位字母化</b>（8 位及以上时末位数字换成 A-J 字母），
     * 因为 Qmsg 实测会拦截连续 8 位以上的数字串。游戏内显示仍是原始坐标。</p>
     */
    @Rule(categories = {RuleCategory.FEATURE, RuleCategory.COMMAND, "acg"},
            options = {"true", "false", "ops", "0", "1", "2", "3", "4"})
    public static String worldEaterQQ = "ops";
}
