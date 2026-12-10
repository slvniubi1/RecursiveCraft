package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** 服务端返回的机器状态快照；仅传输展示文本，不允许客户端修改机器。 */
public record MachineStatusPayload(String machineName, String heading, List<String> lines)
        implements CustomPacketPayload {
    public static final Type<MachineStatusPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "machine_status"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MachineStatusPayload> CODEC =
            StreamCodec.of(MachineStatusPayload::encode, MachineStatusPayload::decode);

    public MachineStatusPayload {
        machineName = bounded(machineName, 64);
        heading = bounded(heading, 256);
        lines = lines == null ? List.of() : lines.stream()
                .map(line -> bounded(line, 256))
                .toList();
    }

    private static String bounded(String value, int maxCodePoints) {
        if (value == null || value.isEmpty()) return "";
        return value.codePoints().limit(maxCodePoints)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();
    }

    private static void encode(RegistryFriendlyByteBuf buf, MachineStatusPayload payload) {
        buf.writeUtf(payload.machineName(), 64);
        buf.writeUtf(payload.heading(), 256);
        buf.writeVarInt(Math.min(payload.lines().size(), 32));
        for (String line : payload.lines().stream().limit(32).toList()) {
            buf.writeUtf(line, 256);
        }
    }

    private static MachineStatusPayload decode(RegistryFriendlyByteBuf buf) {
        String name = buf.readUtf(64);
        String heading = buf.readUtf(256);
        int count = buf.readVarInt();
        if (count < 0 || count > 32) throw new DecoderException("Invalid machine status line count: " + count);
        List<String> lines = new ArrayList<>(count);
        for (int i = 0; i < count; i++) lines.add(buf.readUtf(256));
        return new MachineStatusPayload(name, heading, List.copyOf(lines));
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
