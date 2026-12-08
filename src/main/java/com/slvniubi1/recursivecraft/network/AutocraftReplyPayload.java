package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 提交请求的处理结果，回发给合成树界面就地显示。
 *
 * <p>只带一个等级和一行文字，不把 RS 的模型暴露给客户端。</p>
 */
public record AutocraftReplyPayload(Kind kind, String message) implements CustomPacketPayload {

    public enum Kind {
        /** 任务已创建 */
        SUCCESS,
        /** 已有同类任务、数量会合并等非致命情况 */
        WARN,
        /** 缺样板、缺材料、没有网络 */
        ERROR,
        /** 计算中，先把按钮置灰 */
        PENDING
    }

    public static final Type<AutocraftReplyPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "autocraft_reply"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AutocraftReplyPayload> CODEC =
            StreamCodec.of(AutocraftReplyPayload::encode, AutocraftReplyPayload::decode);

    private static final Kind[] KINDS = Kind.values();

    public static AutocraftReplyPayload of(Kind kind, String message) {
        return new AutocraftReplyPayload(kind, message);
    }

    private static void encode(RegistryFriendlyByteBuf buf, AutocraftReplyPayload p) {
        buf.writeVarInt(p.kind.ordinal());
        buf.writeUtf(p.message, 512);
    }

    private static AutocraftReplyPayload decode(RegistryFriendlyByteBuf buf) {
        int ordinal = buf.readVarInt();
        if (ordinal < 0 || ordinal >= KINDS.length) {
            throw new DecoderException("Invalid autocraft reply kind: " + ordinal);
        }
        return new AutocraftReplyPayload(KINDS[ordinal], buf.readUtf(512));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
