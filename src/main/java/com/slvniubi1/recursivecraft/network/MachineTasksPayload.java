package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import com.slvniubi1.recursivecraft.autocraft.MachineExecutionTask;
import com.slvniubi1.recursivecraft.autocraft.MachineExecutionTaskManager;
import net.minecraft.server.level.ServerPlayer;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 有界机器任务快照；只传标识和数值，不传世界对象。 */
public record MachineTasksPayload(List<Entry> tasks) implements CustomPacketPayload {
    public static final int MAX_TASKS = 16;

    public record Entry(UUID id, String dimension, int x, int y, int z,
                        String blockId, String recipeId, long totalCrafts,
                        long completedCrafts, String state, String message,
                        List<UUID> prerequisites, List<String> recoveryItems, String recoveryStatus) {
        public Entry { prerequisites = prerequisites == null ? List.of() : List.copyOf(prerequisites); recoveryItems = recoveryItems == null ? List.of() : List.copyOf(recoveryItems); recoveryStatus = recoveryStatus == null ? "" : recoveryStatus; }
    }

    public static final Type<MachineTasksPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "machine_tasks"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MachineTasksPayload> CODEC =
            StreamCodec.of(MachineTasksPayload::encode, MachineTasksPayload::decode);

    public MachineTasksPayload {
        tasks = tasks == null ? List.of() : List.copyOf(tasks);
        if (tasks.size() > MAX_TASKS) throw new IllegalArgumentException("too many machine tasks");
    }

    public static MachineTasksPayload from(List<MachineExecutionTask> source, ServerPlayer player) {
        return new MachineTasksPayload(source.stream().limit(MAX_TASKS).map(task ->
                new Entry(task.id(), task.dimension().toString(), task.position().getX(),
                        task.position().getY(), task.position().getZ(), task.blockId().toString(),
                        task.recipeId().toString(), task.totalCrafts(), task.completedCrafts(),
                        task.state().name(), task.message(), MachineExecutionTaskManager.prerequisites(player, task.id()), MachineExecutionTaskManager.materialRecoveryRecords(player).stream().filter(record -> record.taskId().equals(task.id())).flatMap(record -> record.items().stream()).limit(16).map(stack -> stack.getHoverName().getString() + " ×" + stack.getCount()).toList(), MachineExecutionTaskManager.materialRecoveryRecords(player).stream().filter(record -> record.taskId().equals(task.id())).map(MachineExecutionTaskManager.MaterialRecoveryRecord::status).findFirst().orElse(""))).toList());
    }

    private static void encode(RegistryFriendlyByteBuf buf, MachineTasksPayload payload) {
        buf.writeVarInt(payload.tasks().size());
        for (Entry e : payload.tasks()) {
            buf.writeUUID(e.id());
            buf.writeUtf(e.dimension(), 128);
            buf.writeInt(e.x()); buf.writeInt(e.y()); buf.writeInt(e.z());
            buf.writeUtf(e.blockId(), 256);
            buf.writeUtf(e.recipeId(), 256);
            buf.writeVarLong(e.totalCrafts());
            buf.writeVarLong(e.completedCrafts());
            buf.writeUtf(e.state(), 32);
            buf.writeUtf(e.message(), 256);
            buf.writeVarInt(e.prerequisites().size());
            for (UUID prerequisite : e.prerequisites()) buf.writeUUID(prerequisite);
            buf.writeVarInt(e.recoveryItems().size());
            for (String item : e.recoveryItems()) buf.writeUtf(item, 128);
            buf.writeUtf(e.recoveryStatus(), 32);
        }
    }

    private static MachineTasksPayload decode(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_TASKS) throw new DecoderException("Invalid machine task count: " + count);
        List<Entry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            UUID id = buf.readUUID();
            String dimension = buf.readUtf(128);
            int x = buf.readInt(), y = buf.readInt(), z = buf.readInt();
            String blockId = buf.readUtf(256), recipeId = buf.readUtf(256);
            long total = buf.readVarLong(), completed = buf.readVarLong();
            String state = buf.readUtf(32), message = buf.readUtf(256);
            int prerequisiteCount = buf.readVarInt();
            if (prerequisiteCount < 0 || prerequisiteCount > 32) throw new DecoderException("Invalid prerequisite count: " + prerequisiteCount);
            List<UUID> prerequisites = new ArrayList<>(prerequisiteCount);
            for (int j = 0; j < prerequisiteCount; j++) prerequisites.add(buf.readUUID());
            int recoveryCount = buf.readVarInt();
            if (recoveryCount < 0 || recoveryCount > 16) throw new DecoderException("Invalid recovery item count: " + recoveryCount);
            List<String> recoveryItems = new ArrayList<>(recoveryCount);
            for (int j = 0; j < recoveryCount; j++) recoveryItems.add(buf.readUtf(128));
            String recoveryStatus = buf.readUtf(32);
            if (total < 1 || total > 99_999 || completed < 0 || completed > total) {
                throw new DecoderException("Invalid machine task progress");
            }
            entries.add(new Entry(id, dimension, x, y, z, blockId, recipeId,
                    total, completed, state, message, prerequisites, recoveryItems, recoveryStatus));
        }
        return new MachineTasksPayload(entries);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
