package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import com.slvniubi1.recursivecraft.plan.CraftBatches;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 合成清单批次库操作请求（0.28）。
 *
 * <ul>
 *   <li>{@link Action#SAVE}：把当前清单存成命名批次（同名覆盖）</li>
 *   <li>{@link Action#LOAD}：把命名批次灌回当前清单</li>
 *   <li>{@link Action#DELETE}：删除命名批次</li>
 *   <li>{@link Action#OPEN}：请求服务端回一份完整批次列表</li>
 * </ul>
 */
public record CraftBatchActionPayload(Action action, String name)
        implements CustomPacketPayload {

    public enum Action { SAVE, LOAD, DELETE, OPEN }

    public static final Type<CraftBatchActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    RecursiveCraft.MOD_ID, "craft_batch_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CraftBatchActionPayload> CODEC =
            StreamCodec.of(CraftBatchActionPayload::encode, CraftBatchActionPayload::decode);

    private static final Action[] ACTIONS = Action.values();

    public static CraftBatchActionPayload save(String name) {
        return new CraftBatchActionPayload(Action.SAVE, name == null ? "" : name);
    }

    public static CraftBatchActionPayload load(String name) {
        return new CraftBatchActionPayload(Action.LOAD, name == null ? "" : name);
    }

    public static CraftBatchActionPayload delete(String name) {
        return new CraftBatchActionPayload(Action.DELETE, name == null ? "" : name);
    }

    public static CraftBatchActionPayload open() {
        return new CraftBatchActionPayload(Action.OPEN, "");
    }

    private static void encode(RegistryFriendlyByteBuf buf, CraftBatchActionPayload p) {
        buf.writeVarInt(p.action.ordinal());
        buf.writeUtf(p.name == null ? "" : p.name, CraftBatches.MAX_NAME);
    }

    private static CraftBatchActionPayload decode(RegistryFriendlyByteBuf buf) {
        int ordinal = buf.readVarInt();
        if (ordinal < 0 || ordinal >= ACTIONS.length) {
            throw new DecoderException("Invalid craft batch action: " + ordinal);
        }
        String name = buf.readUtf(CraftBatches.MAX_NAME);
        if (name.length() > CraftBatches.MAX_NAME) {
            throw new DecoderException("Craft batch name too large");
        }
        return new CraftBatchActionPayload(ACTIONS[ordinal], name);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
