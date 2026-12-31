package com.acg.carpet.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端与服务端之间的握手包。
 *
 * <p>客户端装了这个模组时，进服后会主动发一次，带上自己的模组版本。
 * 服务端收到就记下"这个玩家装了模组、版本是多少"。</p>
 *
 * <p>用途：{@code /tradelist} 打开的界面依赖客户端自绘，
 * 没装模组的客户端只会看到一个装满纸的原版箱子，既不能搜也不能点。
 * 所以服务端在开界面前先用这个握手结果判断，没装就直接拒绝。</p>
 *
 * <h2>这个包的结构是冻结的，不要加字段</h2>
 * 它的编解码由双方的模组版本各自决定，服务端按自己那份去读。
 * 一旦给这里加字段，旧服务端读新客户端的包就会多出几个字节，
 * 直接抛 {@code DecoderException: Packet ... was larger than I expected}，
 * 玩家表现为"连接已丢失"，而且报错里完全看不出是模组的问题。
 *
 * <p>真要传新东西，另开一个通道（见 {@link ACGTweakPayload}），
 * 由发送方先用 {@code canSend} 判断对方认不认，不认就不发。</p>
 *
 * @param version 客户端模组版本，仅用于展示与最低版本比较
 */
public record ACGHandshakePayload(String version) implements CustomPacketPayload
{
    /** 通道 id：carpetacg:hello */
    public static final CustomPacketPayload.Type<ACGHandshakePayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("carpetacg", "hello"));

    /** 只有版本号一个字段，用字符串编解码。这个结构永远不变。 */
    public static final StreamCodec<FriendlyByteBuf, ACGHandshakePayload> CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.STRING_UTF8, ACGHandshakePayload::version,
                    ACGHandshakePayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type()
    {
        return TYPE;
    }
}
