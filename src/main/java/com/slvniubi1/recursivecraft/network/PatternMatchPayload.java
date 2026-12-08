package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C（0.24）：规划配方与网络样板内容的对比结果。
 *
 * <p>每个不一致项给出「树里选的配方原料」与「网络样板里的原料」，
 * 让玩家可以判断是换配方还是补样板。</p>
 */
public record PatternMatchPayload(boolean list, int checked, boolean networkFound,
                                  int patternedCount, int readCount, List<Mismatch> mismatches)
        implements CustomPacketPayload {

    private static final int MAX_MISMATCHES = 128;
    private static final int MAX_INPUTS = 16;

    public record Mismatch(ItemStack stack, long crafts,
                           List<ItemStack> planned, List<ItemStack> patterned) {}

    public static final Type<PatternMatchPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "pattern_match"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PatternMatchPayload> CODEC =
            StreamCodec.of(PatternMatchPayload::encode, PatternMatchPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, PatternMatchPayload payload) {
        buf.writeBoolean(payload.list);
        buf.writeVarInt(payload.checked);
        buf.writeBoolean(payload.networkFound);
        buf.writeVarInt(payload.patternedCount);
        buf.writeVarInt(payload.readCount);
        buf.writeVarInt(Math.min(payload.mismatches().size(), MAX_MISMATCHES));
        for (int i = 0; i < payload.mismatches().size() && i < MAX_MISMATCHES; i++) {
            Mismatch m = payload.mismatches().get(i);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, m.stack());
            buf.writeVarLong(m.crafts());
            writeInputs(buf, m.planned());
            writeInputs(buf, m.patterned());
        }
    }

    private static void writeInputs(RegistryFriendlyByteBuf buf, List<ItemStack> inputs) {
        buf.writeVarInt(Math.min(inputs.size(), MAX_INPUTS));
        for (int i = 0; i < inputs.size() && i < MAX_INPUTS; i++) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, inputs.get(i));
        }
    }

    private static List<ItemStack> readInputs(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_INPUTS) {
            throw new DecoderException("Invalid pattern input count: " + count);
        }
        List<ItemStack> inputs = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            inputs.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
        }
        return List.copyOf(inputs);
    }

    private static PatternMatchPayload decode(RegistryFriendlyByteBuf buf) {
        boolean list = buf.readBoolean();
        int checked = buf.readVarInt();
        boolean networkFound = buf.readBoolean();
        int patternedCount = buf.readVarInt();
        int readCount = buf.readVarInt();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_MISMATCHES) {
            throw new DecoderException("Invalid pattern mismatch count: " + count);
        }
        List<Mismatch> mismatches = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ItemStack stack = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            long crafts = buf.readVarLong();
            mismatches.add(new Mismatch(stack, crafts, readInputs(buf), readInputs(buf)));
        }
        return new PatternMatchPayload(list, checked, networkFound, patternedCount, readCount,
                List.copyOf(mismatches));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
