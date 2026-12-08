package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 样板方案库操作请求（0.16）。
 *
 * <ul>
 *   <li>{@link Action#SAVE}：保存 / 覆盖一份方案（同名覆盖）</li>
 *   <li>{@link Action#DELETE}：按名字删除</li>
 *   <li>{@link Action#OPEN}：请求服务端回一份完整列表</li>
 * </ul>
 */
public record PatternPlanActionPayload(Action action, String name, String json)
        implements CustomPacketPayload {

    public enum Action { SAVE, DELETE, OPEN }

    public static final Type<PatternPlanActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    RecursiveCraft.MOD_ID, "pattern_plan_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PatternPlanActionPayload> CODEC =
            StreamCodec.of(PatternPlanActionPayload::encode, PatternPlanActionPayload::decode);

    private static final Action[] ACTIONS = Action.values();

    public static PatternPlanActionPayload save(PatternPlan.Plan plan) {
        return new PatternPlanActionPayload(Action.SAVE, plan.name(), PatternPlan.toJson(plan));
    }

    public static PatternPlanActionPayload save(String json) {
        return new PatternPlanActionPayload(Action.SAVE, "", json == null ? "" : json);
    }

    public static PatternPlanActionPayload delete(String name) {
        return new PatternPlanActionPayload(Action.DELETE, name == null ? "" : name, "");
    }

    public static PatternPlanActionPayload open() {
        return new PatternPlanActionPayload(Action.OPEN, "", "");
    }

    private static void encode(RegistryFriendlyByteBuf buf, PatternPlanActionPayload p) {
        buf.writeVarInt(p.action.ordinal());
        buf.writeUtf(p.name == null ? "" : p.name, PatternPlan.MAX_NAME);
        buf.writeUtf(p.json == null ? "" : p.json, PatternPlan.MAX_JSON);
    }

    private static PatternPlanActionPayload decode(RegistryFriendlyByteBuf buf) {
        int ordinal = buf.readVarInt();
        if (ordinal < 0 || ordinal >= ACTIONS.length) {
            throw new DecoderException("Invalid pattern plan action: " + ordinal);
        }
        String name = buf.readUtf(PatternPlan.MAX_NAME);
        String json = buf.readUtf(PatternPlan.MAX_JSON);
        if (json.length() > PatternPlan.MAX_JSON) {
            throw new DecoderException("Pattern plan JSON too large");
        }
        return new PatternPlanActionPayload(ACTIONS[ordinal], name, json);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
