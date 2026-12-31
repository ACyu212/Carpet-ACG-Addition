package com.acg.carpet.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 客户端与服务端之间的握手包。
 *
 * <p>客户端装了这个模组时，进服后会主动发一次，带上自己的模组版本。
 * 服务端收到就记下"这个玩家装了模组、版本是多少"。</p>
 *
 * <p>用途：{@code /tradelist} 打开的界面依赖客户端自绘，
 * 没装模组的客户端只会看到一个装满纸的原版箱子，既不能搜也不能点。
 * 所以服务端在开界面前先用这个握手结果判断，没装就直接拒绝。</p>
 */
public record ACGHandshakePayload(String version) implements CustomPacketPayload
{
    /** 通道 id：acg:hello */
    public static final CustomPacketPayload.Type<ACGHandshakePayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("carpetacg", "hello"));

    /** 只有版本号一个字段，用字符串编解码 */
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
