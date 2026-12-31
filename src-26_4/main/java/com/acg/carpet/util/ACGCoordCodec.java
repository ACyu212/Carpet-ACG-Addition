package com.acg.carpet.util;

/**
 * 坐标的「末位字母化」编解码。
 *
 * <h2>为什么要编码</h2>
 * QQ 消息推送服务 Qmsg 会拦截内容中的<b>连续数字串</b>：实测 7 位以内放行，
 * 8 位及以上整条消息判违规（提交时返回成功，异步审核才判违规，必须查 msgId 才知道）。
 *
 * <p>MC 世界边界是 ±29,999,872，坐标最多 8 位。把最后一位数字换成字母后，
 * 连续数字串最多只剩 7 位，消息就能通过检测，而且信息完全无损。</p>
 *
 * <h2>映射</h2>
 * <pre>
 * 1→A  2→B  3→C  4→D  5→E  6→F  7→G  8→H  9→I  0→J
 * </pre>
 * 注意 0 映射到 J，不是 A。这样 0-9 全部覆盖。
 *
 * <h2>什么时候编码</h2>
 * 只在坐标的绝对值的整数部分<b>达到 8 位</b>时编码末位；
 * 7 位及以下原样输出，保持可读性。负号保留。
 *
 * <p>示例：</p>
 * <pre>
 * 29999872  → 2999987B
 * -29999872 → -2999987B
 * 5678      → 5678        （不足 8 位，不编码）
 * -64       → -64
 * </pre>
 */
public final class ACGCoordCodec
{
    /** 数字 → 字母，下标就是数字本身 */
    private static final char[] DIGIT_TO_LETTER =
            {'J', 'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I'};

    /** 字母 → 数字 */
    private static final int[] LETTER_TO_DIGIT = new int[26];

    static
    {
        java.util.Arrays.fill(LETTER_TO_DIGIT, -1);
        for (int digit = 0; digit < 10; digit++)
        {
            LETTER_TO_DIGIT[DIGIT_TO_LETTER[digit] - 'A'] = digit;
        }
    }

    /** 达到这个位数才需要编码 */
    private static final int ENCODE_THRESHOLD_DIGITS = 8;

    private ACGCoordCodec()
    {
    }

    /**
     * 格式化一个坐标分量：8 位及以上时把末位换成字母，否则原样。
     *
     * @param value 坐标值（小数会被截断取整）
     * @return 可直接放进消息的字符串
     */
    public static String format(double value)
    {
        // 小数直接转整数：世吞是几十格的大机器，差 1 格不影响找人，
        // 而小数点会让"数字串"的判定更不可预测，索性去掉。
        long rounded = (long) value;
        return format(rounded);
    }

    /**
     * 格式化一个整数坐标分量。
     */
    public static String format(long value)
    {
        boolean negative = value < 0;
        // 用 long 的最小值取绝对值会溢出，这里先钳一下。
        // MC 坐标远达不到这个量级，纯粹是防御。
        long abs = negative ? (value == Long.MIN_VALUE ? Long.MAX_VALUE : -value) : value;

        String digits = Long.toString(abs);
        if (digits.length() < ENCODE_THRESHOLD_DIGITS)
        {
            return negative ? "-" + digits : digits;
        }

        int lastDigit = digits.charAt(digits.length() - 1) - '0';
        String encoded = digits.substring(0, digits.length() - 1) + DIGIT_TO_LETTER[lastDigit];
        return negative ? "-" + encoded : encoded;
    }

    /**
     * 把 {@link #format(long)} 的输出还原成坐标值。
     *
     * <p>末位是字母就还原成数字，是数字就原样保留（说明当初不足 8 位没编码）。</p>
     *
     * @param text 形如 {@code 2999987B} 或 {@code -64} 的字符串
     * @return 还原后的坐标值
     * @throws IllegalArgumentException 格式不合法
     */
    public static long parse(String text)
    {
        if (text == null || text.isEmpty())
            throw new IllegalArgumentException("坐标为空");

        String s = text.trim();
        boolean negative = false;
        if (s.startsWith("-"))
        {
            negative = true;
            s = s.substring(1);
        }
        else if (s.startsWith("+"))
        {
            s = s.substring(1);
        }

        if (s.isEmpty())
            throw new IllegalArgumentException("坐标为空：" + text);

        // 末位是字母？是的话还原成数字
        char last = s.charAt(s.length() - 1);
        if (last >= 'A' && last <= 'Z')
        {
            int digit = LETTER_TO_DIGIT[last - 'A'];
            if (digit < 0)
                throw new IllegalArgumentException("无法识别的字母：" + last);
            s = s.substring(0, s.length() - 1) + digit;
        }

        // 剩下的必须全是数字
        for (int i = 0; i < s.length(); i++)
        {
            char c = s.charAt(i);
            if (c < '0' || c > '9')
                throw new IllegalArgumentException("无法识别的字符：" + c);
        }

        long abs;
        try
        {
            abs = Long.parseLong(s);
        }
        catch (NumberFormatException e)
        {
            throw new IllegalArgumentException("坐标超出范围：" + text);
        }
        return negative ? -abs : abs;
    }

    /**
     * 把形如 {@code 2999987B, -64, 2999987B} 的三段坐标还原。
     *
     * @param text 逗号分隔的三个分量
     * @return 长度 3 的数组，顺序为 X, Y, Z
     */
    public static long[] parseTriple(String text)
    {
        if (text == null)
            throw new IllegalArgumentException("坐标为空");

        String[] parts = text.split("[,\\s/]+");
        // 过滤掉空串（比如末尾多了个逗号）
        java.util.List<String> nonEmpty = new java.util.ArrayList<>(3);
        for (String part : parts)
        {
            if (!part.isEmpty())
                nonEmpty.add(part);
        }
        if (nonEmpty.size() != 3)
            throw new IllegalArgumentException("需要三个坐标分量，实际 " + nonEmpty.size() + " 个");

        return new long[]{
                parse(nonEmpty.get(0)),
                parse(nonEmpty.get(1)),
                parse(nonEmpty.get(2))
        };
    }

    /** 供调试与文档使用：返回映射表说明。 */
    public static String mappingTable()
    {
        StringBuilder sb = new StringBuilder();
        for (int digit = 0; digit < 10; digit++)
        {
            sb.append(digit).append('→').append(DIGIT_TO_LETTER[digit]);
            if (digit < 9)
                sb.append("  ");
        }
        return sb.toString();
    }
}
