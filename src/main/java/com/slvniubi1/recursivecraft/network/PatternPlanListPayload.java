package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** 服务端的样板方案库列表，每个方案仍以 JSON 字符串传输，客户端自己解析。 */
public record PatternPlanListPayload(List<String> plans) implements CustomPacketPayload {

    public static final Type<PatternPlanListPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "pattern_plans"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PatternPlanListPayload> CODEC =
            StreamCodec.of(PatternPlanListPayload::encode, PatternPlanListPayload::decode);

    public static PatternPlanListPayload of(List<PatternPlan.Plan> plans) {
        List<String> json = new ArrayList<>(plans.size());
        for (PatternPlan.Plan plan : plans) json.add(PatternPlan.toJson(plan));
        return new PatternPlanListPayload(List.copyOf(json));
    }

    private static void encode(RegistryFriendlyByteBuf buf, PatternPlanListPayload p) {
        buf.writeVarInt(p.plans().size());
        for (String plan : p.plans()) buf.writeUtf(plan, PatternPlan.MAX_JSON);
    }

    private static PatternPlanListPayload decode(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > PatternPlan.MAX_PLANS) {
            throw new DecoderException("Invalid pattern plan count: " + count);
        }
        List<String> plans = new ArrayList<>(count);
        for (int i = 0; i < count; i++) plans.add(buf.readUtf(PatternPlan.MAX_JSON));
        return new PatternPlanListPayload(List.copyOf(plans));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
