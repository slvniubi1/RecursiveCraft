package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * 客户端 → 服务端：请求对某个物品的候选配方做对比（0.12）。
 *
 * <p>{@code recipeId} 是树里这一行当前用的配方，服务端把它排在对比第一列并标「当前」；
 * 为空时由服务端自己算出默认解。</p>
 */
public record CompareRecipesPayload(ItemStack target, int count, String recipeId)
        implements CustomPacketPayload {

    public static final Type<CompareRecipesPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "compare_recipes"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CompareRecipesPayload> CODEC =
            StreamCodec.of(CompareRecipesPayload::encode, CompareRecipesPayload::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static void encode(RegistryFriendlyByteBuf buf, CompareRecipesPayload payload) {
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, payload.target);
        buf.writeVarInt(payload.count);
        buf.writeUtf(payload.recipeId(), 256);
    }

    private static CompareRecipesPayload decode(RegistryFriendlyByteBuf buf) {
        ItemStack target = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        int count = Math.max(0, Math.min(99_999, buf.readVarInt()));
        return new CompareRecipesPayload(target, count, buf.readUtf(256));
    }
}
