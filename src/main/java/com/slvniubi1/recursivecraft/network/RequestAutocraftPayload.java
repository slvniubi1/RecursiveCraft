package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * 客户端在合成树界面点「提交」时发的请求。
 *
 * <p>0.8 起不再借用 {@code /rccraft auto} 命令：命令需要权限、会进聊天记录，
 * 而且部分服务端会拦截玩家发送的命令。这里直接走自定义通道。</p>
 */
public record RequestAutocraftPayload(ItemStack target, int count) implements CustomPacketPayload {

    public static final Type<RequestAutocraftPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "request_autocraft"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestAutocraftPayload> CODEC =
            StreamCodec.of(RequestAutocraftPayload::encode, RequestAutocraftPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, RequestAutocraftPayload p) {
        ItemStack.STREAM_CODEC.encode(buf, p.target);
        buf.writeVarInt(p.count);
    }

    private static RequestAutocraftPayload decode(RegistryFriendlyByteBuf buf) {
        ItemStack target = ItemStack.STREAM_CODEC.decode(buf);
        int count = buf.readVarInt();
        if (count < 0 || count > 1_000_000) {
            throw new DecoderException("Invalid autocraft count: " + count);
        }
        return new RequestAutocraftPayload(target, count);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
