package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/** 独立机器任务面板操作：刷新，或取消指定排队任务。 */
public record MachineTaskActionPayload(Action action, UUID taskId) implements CustomPacketPayload {
    public enum Action { REFRESH, CANCEL, QUEUE_NEXT_STEP, ACKNOWLEDGE_RECOVERY }
    private static final Action[] ACTIONS = Action.values();

    public static final Type<MachineTaskActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "machine_task_action"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MachineTaskActionPayload> CODEC =
            StreamCodec.of(MachineTaskActionPayload::encode, MachineTaskActionPayload::decode);

    public static MachineTaskActionPayload refresh() {
        return new MachineTaskActionPayload(Action.REFRESH, null);
    }
    public static MachineTaskActionPayload cancel(UUID id) {
        return new MachineTaskActionPayload(Action.CANCEL, id);
    }
    public static MachineTaskActionPayload queueNextStep() {
        return new MachineTaskActionPayload(Action.QUEUE_NEXT_STEP, null);
    }
    public static MachineTaskActionPayload acknowledgeRecovery(UUID id) {
        return new MachineTaskActionPayload(Action.ACKNOWLEDGE_RECOVERY, id);
    }

    private static void encode(RegistryFriendlyByteBuf buf, MachineTaskActionPayload payload) {
        buf.writeVarInt(payload.action().ordinal());
        buf.writeBoolean(payload.taskId() != null);
        if (payload.taskId() != null) buf.writeUUID(payload.taskId());
    }
    private static MachineTaskActionPayload decode(RegistryFriendlyByteBuf buf) {
        int ordinal = buf.readVarInt();
        if (ordinal < 0 || ordinal >= ACTIONS.length) throw new DecoderException("Invalid machine task action");
        UUID id = buf.readBoolean() ? buf.readUUID() : null;
        boolean requiresTask = ACTIONS[ordinal] == Action.CANCEL
                || ACTIONS[ordinal] == Action.ACKNOWLEDGE_RECOVERY;
        if (requiresTask != (id != null)) {
            throw new DecoderException("Machine task action/id mismatch");
        }
        return new MachineTaskActionPayload(ACTIONS[ordinal], id);
    }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
