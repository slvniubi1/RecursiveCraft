package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record MachineWorkstationActionPayload(String action, String name) implements CustomPacketPayload {
    public static final Type<MachineWorkstationActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "machine_workstation_action"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MachineWorkstationActionPayload> CODEC =
            StreamCodec.of(MachineWorkstationActionPayload::encode, MachineWorkstationActionPayload::decode);
    private static void encode(RegistryFriendlyByteBuf buf, MachineWorkstationActionPayload payload) {
        buf.writeUtf(payload.action() == null ? "list" : payload.action(), 16);
        buf.writeUtf(payload.name() == null ? "" : payload.name(), 24);
    }
    private static MachineWorkstationActionPayload decode(RegistryFriendlyByteBuf buf) {
        return new MachineWorkstationActionPayload(buf.readUtf(16), buf.readUtf(24));
    }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
