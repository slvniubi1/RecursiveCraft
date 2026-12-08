package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** C2S（0.24）：请求对当前目标 / 清单做「配方与网络样板一致性」检查。 */
public record RequestPatternMatchPayload(boolean list, ItemStack target, int count)
        implements CustomPacketPayload {

    public static final Type<RequestPatternMatchPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    RecursiveCraft.MOD_ID, "request_pattern_match"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestPatternMatchPayload> CODEC =
            StreamCodec.of(RequestPatternMatchPayload::encode, RequestPatternMatchPayload::decode);

    public static RequestPatternMatchPayload ofList() {
        return new RequestPatternMatchPayload(true, ItemStack.EMPTY, 0);
    }

    public static RequestPatternMatchPayload of(ItemStack target, int count) {
        return new RequestPatternMatchPayload(false, target, count);
    }

    private static void encode(RegistryFriendlyByteBuf buf, RequestPatternMatchPayload payload) {
        buf.writeBoolean(payload.list);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, payload.target);
        buf.writeVarInt(payload.count);
    }

    private static RequestPatternMatchPayload decode(RegistryFriendlyByteBuf buf) {
        boolean list = buf.readBoolean();
        ItemStack target = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        int count = Math.max(0, Math.min(99_999, buf.readVarInt()));
        return new RequestPatternMatchPayload(list, target, count);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
