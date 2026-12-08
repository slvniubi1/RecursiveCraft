package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * C2S（0.21）：请求对整份清单（或当前目标）做材料级精算。
 */
public record RequestOrderAuditPayload(boolean list, ItemStack target, int count)
        implements CustomPacketPayload {

    public static final Type<RequestOrderAuditPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    RecursiveCraft.MOD_ID, "request_order_audit"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestOrderAuditPayload> CODEC =
            StreamCodec.of(RequestOrderAuditPayload::encode, RequestOrderAuditPayload::decode);

    public static RequestOrderAuditPayload ofList() {
        return new RequestOrderAuditPayload(true, ItemStack.EMPTY, 0);
    }

    public static RequestOrderAuditPayload of(ItemStack target, int count) {
        return new RequestOrderAuditPayload(false, target, count);
    }

    private static void encode(RegistryFriendlyByteBuf buf, RequestOrderAuditPayload payload) {
        buf.writeBoolean(payload.list);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, payload.target);
        buf.writeVarInt(payload.count);
    }

    private static RequestOrderAuditPayload decode(RegistryFriendlyByteBuf buf) {
        boolean list = buf.readBoolean();
        ItemStack target = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        int count = Math.max(0, Math.min(99_999, buf.readVarInt()));
        return new RequestOrderAuditPayload(list, target, count);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
