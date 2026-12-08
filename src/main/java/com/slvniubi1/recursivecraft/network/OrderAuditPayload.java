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
 * S2C（0.21）：整单材料精算结果。
 *
 * <p>把清单里所有目标的基础材料需求合并（共享材料只算一次），与提交网络的库存对账；
 * 同时列出没有 RS 样板的合成步骤。回答两个问题：
 * 「还缺哪些基础材料」以及「哪几步必须手搓」。</p>
 */
public record OrderAuditPayload(boolean list, int targetCount, String stockLabel,
                                List<MaterialEntry> materials, List<ItemStack> patternGaps,
                                long totalNeed, long totalCovered, long totalShortfall,
                                int craftKinds, int patternedCrafts,
                                boolean stockAvailable, boolean patternKnown)
        implements CustomPacketPayload {

    private static final int MAX_MATERIALS = 256;
    private static final int MAX_GAPS = 256;

    public record MaterialEntry(ItemStack stack, long need, long covered,
                                long shortfall, byte pattern, String hint) {}

    public static final Type<OrderAuditPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "order_audit"));

    public static final StreamCodec<RegistryFriendlyByteBuf, OrderAuditPayload> CODEC =
            StreamCodec.of(OrderAuditPayload::encode, OrderAuditPayload::decode);

    public int shortfallKinds() {
        int n = 0;
        for (MaterialEntry e : materials) {
            if (e.shortfall() > 0) n++;
        }
        return n;
    }

    public int missingPatternKinds() {
        return patternKnown ? craftKinds - patternedCrafts : -1;
    }

    public boolean fullyFeasible() {
        return stockAvailable && patternKnown
                && totalShortfall <= 0 && missingPatternKinds() <= 0;
    }

    private static void encode(RegistryFriendlyByteBuf buf, OrderAuditPayload payload) {
        buf.writeBoolean(payload.list);
        buf.writeVarInt(payload.targetCount);
        buf.writeUtf(payload.stockLabel);
        buf.writeVarInt(Math.min(payload.materials().size(), MAX_MATERIALS));
        for (int i = 0; i < payload.materials().size() && i < MAX_MATERIALS; i++) {
            MaterialEntry entry = payload.materials().get(i);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, entry.stack());
            buf.writeVarLong(entry.need());
            buf.writeVarLong(entry.covered());
            buf.writeVarLong(entry.shortfall());
            buf.writeByte(entry.pattern());
            buf.writeUtf(entry.hint() == null ? "" : entry.hint(), 256);
        }
        buf.writeVarInt(Math.min(payload.patternGaps().size(), MAX_GAPS));
        for (int i = 0; i < payload.patternGaps().size() && i < MAX_GAPS; i++) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, payload.patternGaps().get(i));
        }
        buf.writeVarLong(payload.totalNeed());
        buf.writeVarLong(payload.totalCovered());
        buf.writeVarLong(payload.totalShortfall());
        buf.writeVarInt(payload.craftKinds());
        buf.writeVarInt(payload.patternedCrafts());
        buf.writeBoolean(payload.stockAvailable());
        buf.writeBoolean(payload.patternKnown());
    }

    private static OrderAuditPayload decode(RegistryFriendlyByteBuf buf) {
        boolean list = buf.readBoolean();
        int targetCount = buf.readVarInt();
        String stockLabel = buf.readUtf();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_MATERIALS) {
            throw new DecoderException("Invalid order audit material count: " + count);
        }
        List<MaterialEntry> materials = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ItemStack stack = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            long need = buf.readVarLong();
            long covered = buf.readVarLong();
            long shortfall = buf.readVarLong();
            byte pattern = buf.readByte();
            String hint = buf.readUtf(256);
            materials.add(new MaterialEntry(stack, need, covered, shortfall, pattern, hint));
        }
        int gaps = buf.readVarInt();
        if (gaps < 0 || gaps > MAX_GAPS) {
            throw new DecoderException("Invalid order audit pattern gap count: " + gaps);
        }
        List<ItemStack> patternGaps = new ArrayList<>(gaps);
        for (int i = 0; i < gaps; i++) {
            patternGaps.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
        }
        return new OrderAuditPayload(list, targetCount, stockLabel, List.copyOf(materials),
                List.copyOf(patternGaps), buf.readVarLong(), buf.readVarLong(), buf.readVarLong(),
                buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), buf.readBoolean());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
