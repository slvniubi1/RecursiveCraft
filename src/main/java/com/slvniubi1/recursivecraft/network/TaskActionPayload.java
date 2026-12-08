package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 任务面板的操作请求：刷新列表 / 取消全部（0.18）。 */
public record TaskActionPayload(Action action) implements CustomPacketPayload {

    public enum Action { REFRESH, CANCEL_ALL }

    public static final Type<TaskActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "task_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TaskActionPayload> CODEC =
            StreamCodec.of(TaskActionPayload::encode, TaskActionPayload::decode);

    private static final Action[] ACTIONS = Action.values();

    public static TaskActionPayload refresh() {
        return new TaskActionPayload(Action.REFRESH);
    }

    public static TaskActionPayload cancelAll() {
        return new TaskActionPayload(Action.CANCEL_ALL);
    }

    private static void encode(RegistryFriendlyByteBuf buf, TaskActionPayload payload) {
        buf.writeVarInt(payload.action().ordinal());
    }

    private static TaskActionPayload decode(RegistryFriendlyByteBuf buf) {
        int ordinal = buf.readVarInt();
        if (ordinal < 0 || ordinal >= ACTIONS.length) {
            throw new DecoderException("Invalid task action: " + ordinal);
        }
        return new TaskActionPayload(ACTIONS[ordinal]);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
