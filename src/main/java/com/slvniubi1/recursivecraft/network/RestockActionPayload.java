package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import com.slvniubi1.recursivecraft.plan.RestockList;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** C2S（0.22）：补料清单的增删改与打开请求。 */
public record RestockActionPayload(Action action, List<ItemStack> stacks, List<Integer> counts,
                                   int index) implements CustomPacketPayload {

    public enum Action { ADD_MISSING, TOGGLE, REMOVE, CLEAR_DONE, CLEAR_ALL, OPEN }

    private static final Action[] ACTIONS = Action.values();
    private static final int MAX_BATCH = 64;

    public static final Type<RestockActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "restock_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RestockActionPayload> CODEC =
            StreamCodec.of(RestockActionPayload::encode, RestockActionPayload::decode);

    public static RestockActionPayload addMissing(List<ItemStack> stacks, List<Integer> counts) {
        return new RestockActionPayload(Action.ADD_MISSING,
                List.copyOf(stacks), List.copyOf(counts), -1);
    }

    public static RestockActionPayload toggle(int index) {
        return new RestockActionPayload(Action.TOGGLE, List.of(), List.of(), index);
    }

    public static RestockActionPayload remove(int index) {
        return new RestockActionPayload(Action.REMOVE, List.of(), List.of(), index);
    }

    public static RestockActionPayload clearDone() {
        return new RestockActionPayload(Action.CLEAR_DONE, List.of(), List.of(), -1);
    }

    public static RestockActionPayload clearAll() {
        return new RestockActionPayload(Action.CLEAR_ALL, List.of(), List.of(), -1);
    }

    public static RestockActionPayload open() {
        return new RestockActionPayload(Action.OPEN, List.of(), List.of(), -1);
    }

    private static void encode(RegistryFriendlyByteBuf buf, RestockActionPayload payload) {
        buf.writeVarInt(payload.action.ordinal());
        int n = Math.min(payload.stacks().size(), MAX_BATCH);
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, payload.stacks().get(i));
            buf.writeVarInt(i < payload.counts().size() ? payload.counts().get(i) : 1);
        }
        buf.writeVarInt(payload.index());
    }

    private static RestockActionPayload decode(RegistryFriendlyByteBuf buf) {
        int ordinal = buf.readVarInt();
        if (ordinal < 0 || ordinal >= ACTIONS.length) {
            throw new DecoderException("Invalid restock action: " + ordinal);
        }
        int n = buf.readVarInt();
        if (n < 0 || n > MAX_BATCH) {
            throw new DecoderException("Invalid restock batch size: " + n);
        }
        List<ItemStack> stacks = new ArrayList<>(n);
        List<Integer> counts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            stacks.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
            counts.add(Math.max(0, Math.min(RestockList.MAX_COUNT, buf.readVarInt())));
        }
        return new RestockActionPayload(ACTIONS[ordinal], List.copyOf(stacks),
                List.copyOf(counts), buf.readVarInt());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
