package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record WorkstationActionPayload(String action, String name) implements CustomPacketPayload {
    public static final Type<WorkstationActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "workstation_action"));
    public static final StreamCodec<RegistryFriendlyByteBuf, WorkstationActionPayload> CODEC =
            StreamCodec.of(WorkstationActionPayload::encode, WorkstationActionPayload::decode);
    private static void encode(RegistryFriendlyByteBuf buf, WorkstationActionPayload payload) {
        buf.writeUtf(payload.action() == null ? "list" : payload.action(), 16);
        buf.writeUtf(payload.name() == null ? "" : payload.name(), 24);
    }
    private static WorkstationActionPayload decode(RegistryFriendlyByteBuf buf) {
        return new WorkstationActionPayload(buf.readUtf(16), buf.readUtf(24));
    }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
