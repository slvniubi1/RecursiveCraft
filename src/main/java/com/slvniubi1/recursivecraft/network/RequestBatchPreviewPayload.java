package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * C2S（0.20）：请求对整份清单（或当前单个目标）做批量预演。
 */
public record RequestBatchPreviewPayload(boolean list, ItemStack target, int count)
        implements CustomPacketPayload {

    public static final Type<RequestBatchPreviewPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    RecursiveCraft.MOD_ID, "request_batch_preview"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestBatchPreviewPayload> CODEC =
            StreamCodec.of(RequestBatchPreviewPayload::encode, RequestBatchPreviewPayload::decode);

    public static RequestBatchPreviewPayload ofList() {
        return new RequestBatchPreviewPayload(true, ItemStack.EMPTY, 0);
    }

    public static RequestBatchPreviewPayload of(ItemStack target, int count) {
        return new RequestBatchPreviewPayload(false, target, count);
    }

    private static void encode(RegistryFriendlyByteBuf buf, RequestBatchPreviewPayload payload) {
        buf.writeBoolean(payload.list);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, payload.target);
        buf.writeVarInt(payload.count);
    }

    private static RequestBatchPreviewPayload decode(RegistryFriendlyByteBuf buf) {
        boolean list = buf.readBoolean();
        ItemStack target = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        int count = Math.max(0, Math.min(99_999, buf.readVarInt()));
        if (!list && target.isEmpty()) {
            throw new DecoderException("Batch preview target is empty");
        }
        return new RequestBatchPreviewPayload(list, target, count);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
