package com.acg.carpet.mixins.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Chat Patches 8.0-alpha.11 在历史已满、两份列表长度均不变时会跳过保存。 */
@Pseudo
@Mixin(targets = "obro1961.chatpatches.ChatLog", remap = false)
public abstract class ChatPatchesLearnHistoryMixin
{
    @Unique
    private static boolean carpetacg$learnAdded;

    // 恢复历史时 addHistory 会提前返回。这里只标记实际追加的命令，不保留命令文本。
    @Inject(method = "addHistory(Ljava/lang/String;)V", at = @At("TAIL"), require = 0)
    private static void carpetacg$afterAddHistory(String message, CallbackInfo ci)
    {
        if (message.startsWith("/WorldEater Learn "))
            carpetacg$learnAdded = true;
    }

    // serialize 先检查用户的保存开关，然后比较消息数，最后才比较历史数。
    // 仅让下一次长度比较失配，沿用原来的写入时机、空列表保护和去重逻辑。
    @ModifyExpressionValue(method = "serialize()V", require = 0, at = @At(value = "FIELD",
            target = "Lobro1961/chatpatches/ChatLog;lastMessageCount:I", ordinal = 0))
    private static int carpetacg$saveChangedHistory(int previousCount)
    {
        if (!carpetacg$learnAdded)
            return previousCount;

        carpetacg$learnAdded = false;
        return -1;
    }
}
