package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

public record MachineWorkstationListPayload(List<Entry> entries, String selected)
        implements CustomPacketPayload {
    public record Entry(String name, String dimension, int x, int y, int z, String blockId,
                        boolean recipeRead, boolean remoteGui, boolean execution) {}
    public static final Type<MachineWorkstationListPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "machine_workstations"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MachineWorkstationListPayload> CODEC =
            StreamCodec.of(MachineWorkstationListPayload::encode, MachineWorkstationListPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, MachineWorkstationListPayload payload) {
        List<Entry> entries = payload.entries() == null ? List.of() : payload.entries();
        buf.writeVarInt(Math.min(entries.size(), 32));
        for (Entry entry : entries.stream().limit(32).toList()) {
            buf.writeUtf(entry.name(), 24);
            buf.writeUtf(entry.dimension(), 128);
            buf.writeVarInt(entry.x()); buf.writeVarInt(entry.y()); buf.writeVarInt(entry.z());
            buf.writeUtf(entry.blockId(), 128);
            buf.writeBoolean(entry.recipeRead());
            buf.writeBoolean(entry.remoteGui());
            buf.writeBoolean(entry.execution());
        }
        buf.writeUtf(payload.selected() == null ? "" : payload.selected(), 24);
    }

    private static MachineWorkstationListPayload decode(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > 32) throw new DecoderException("Invalid machine count: " + count);
        List<Entry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            entries.add(new Entry(buf.readUtf(24), buf.readUtf(128),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(128),
                    buf.readBoolean(), buf.readBoolean(), buf.readBoolean()));
        }
        return new MachineWorkstationListPayload(List.copyOf(entries), buf.readUtf(24));
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
