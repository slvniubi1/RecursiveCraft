package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * C2S（0.19）：把方案库里选中的几份方案的目标物品合并进合成清单。
 *
 * <p>{@code submit=true} 表示合并完立刻走已有的清单提交流程，
 * 一次把整份清单交给 RS 自动合成——这就是「多方案合并提交」。</p>
 */
public record PlansToListPayload(List<String> names, boolean submit) implements CustomPacketPayload {

    public static final Type<PlansToListPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    RecursiveCraft.MOD_ID, "plans_to_list"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PlansToListPayload> CODEC =
            StreamCodec.of(PlansToListPayload::encode, PlansToListPayload::decode);

    private static final int MAX_NAMES = PatternPlan.MAX_PLANS;

    public static PlansToListPayload of(List<String> names, boolean submit) {
        return new PlansToListPayload(List.copyOf(names), submit);
    }

    private static void encode(RegistryFriendlyByteBuf buf, PlansToListPayload payload) {
        buf.writeVarInt(payload.names().size());
        for (String name : payload.names()) buf.writeUtf(name, PatternPlan.MAX_NAME);
        buf.writeBoolean(payload.submit());
    }

    private static PlansToListPayload decode(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_NAMES) {
            throw new DecoderException("Invalid plan names count: " + count);
        }
        List<String> names = new ArrayList<>(count);
        for (int i = 0; i < count; i++) names.add(buf.readUtf(PatternPlan.MAX_NAME));
        return new PlansToListPayload(List.copyOf(names), buf.readBoolean());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
