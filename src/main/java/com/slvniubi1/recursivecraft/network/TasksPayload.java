package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/** 服务端回传当前 RS 网络里正在进行的自动合成任务（0.18）。 */
public record TasksPayload(List<TaskEntry> tasks) implements CustomPacketPayload {

    private static final int MAX_TASKS = 64;

    public record TaskEntry(String label, long amount, String state, int percent) {}

    public static final Type<TasksPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "tasks"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TasksPayload> CODEC =
            StreamCodec.of(TasksPayload::encode, TasksPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, TasksPayload payload) {
        List<TaskEntry> tasks = payload.tasks() == null ? List.of() : payload.tasks();
        buf.writeVarInt(tasks.size());
        for (TaskEntry task : tasks) {
            buf.writeUtf(task.label(), 256);
            buf.writeVarLong(task.amount());
            buf.writeUtf(task.state(), 64);
            buf.writeVarInt(Mth.clamp(task.percent(), 0, 100));
        }
    }

    private static TasksPayload decode(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_TASKS) {
            throw new DecoderException("Invalid task count: " + count);
        }
        List<TaskEntry> tasks = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String label = buf.readUtf(256);
            long amount = buf.readVarLong();
            String state = buf.readUtf(64);
            int percent = Math.max(0, Math.min(100, buf.readVarInt()));
            tasks.add(new TaskEntry(label, amount, state, percent));
        }
        return new TasksPayload(List.copyOf(tasks));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
