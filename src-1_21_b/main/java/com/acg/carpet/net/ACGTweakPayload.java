package com.acg.carpet.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端上报 Tweakeroo「自动切换工具」开关状态的独立通道。
 *
 * <h2>为什么不塞进 {@link ACGHandshakePayload}</h2>
 * 那个包的结构是冻结的：双方按各自模组版本里的定义去编解码，
 * 加字段会让旧服务端读新客户端时多出几个字节，直接断连，
 * 报错还看不出原因。
 *
 * <p>所以新数据单独开一条通道。客户端发送前用
 * {@code ClientPlayNetworking.canSend(TYPE)} 判断服务端认不认这条通道，
 * 不认就静默跳过 —— 旧服务端根本收不到这个包，也就不会崩。</p>
 *
 * <p>代价是新旧混连时这个状态取不到，服务端会当成 {@code false}。
 * 那只是"秒破玻璃不自动换手"，属于安全降级，不会换错东西。</p>
 *
 * @param tweakerooToolSwitch Tweakeroo 的自动切换工具是否开启；没装 Tweakeroo 时恒为 false
 */
public record ACGTweakPayload(boolean tweakerooToolSwitch) implements CustomPacketPayload
{
    /** 通道 id：carpetacg:tweak */
    public static final CustomPacketPayload.Type<ACGTweakPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("carpetacg", "tweak"));

    /** 只有一个布尔值 */
    public static final StreamCodec<FriendlyByteBuf, ACGTweakPayload> CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.BOOL, ACGTweakPayload::tweakerooToolSwitch,
                    ACGTweakPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type()
    {
        return TYPE;
    }
}
