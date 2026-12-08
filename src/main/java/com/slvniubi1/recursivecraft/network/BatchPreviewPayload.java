package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import com.slvniubi1.recursivecraft.autocraft.AutocraftPreview;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C（0.20）：一次批量预演的结果汇总。
 *
 * <p>每条目标单独给出 RS 预演结论、最多能做多少、缺口明细；客户端据此给出
 * 「可提交 / 缺样板 / 缺材料 / 出错」的总览，不用再逐条输命令。</p>
 */
public record BatchPreviewPayload(boolean list, List<PreviewEntry> entries, long createdAt)
        implements CustomPacketPayload {

    private static final int MAX_ENTRIES = 64;
    private static final int MAX_MISSING = 32;

    public record Missing(String label, long amount) {}

    public record PreviewEntry(String label, long count, String type, long maxAmount,
                               List<Missing> missing, int craftKinds, String detail) {}

    public static final Type<BatchPreviewPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "batch_preview"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BatchPreviewPayload> CODEC =
            StreamCodec.of(BatchPreviewPayload::encode, BatchPreviewPayload::decode);

    public static BatchPreviewPayload of(boolean list, List<ItemStack> targets,
                                         List<AutocraftPreview> previews) {
        List<PreviewEntry> entries = new ArrayList<>(Math.min(targets.size(), MAX_ENTRIES));
        for (int i = 0; i < targets.size() && i < previews.size() && i < MAX_ENTRIES; i++) {
            ItemStack target = targets.get(i);
            AutocraftPreview preview = previews.get(i);
            List<Missing> missing = new ArrayList<>();
            for (AutocraftPreview.Entry e : preview.missingEntries()) {
                if (missing.size() >= MAX_MISSING) break;
                missing.add(new Missing(e.label(), e.missing()));
            }
            entries.add(new PreviewEntry(target.getHoverName().getString(), target.getCount(),
                    preview.type().name(), preview.maxAmount(), List.copyOf(missing),
                    preview.craftKinds(), preview.detail()));
        }
        return new BatchPreviewPayload(list, List.copyOf(entries), System.currentTimeMillis());
    }

    public int readyCount() {
        int n = 0;
        for (PreviewEntry e : entries) {
            if ("SUCCESS".equals(e.type())) n++;
        }
        return n;
    }

    public int noPatternCount() {
        int n = 0;
        for (PreviewEntry e : entries) {
            if ("NO_PATTERN".equals(e.type())) n++;
        }
        return n;
    }

    public int missingCount() {
        int n = 0;
        for (PreviewEntry e : entries) {
            if ("MISSING".equals(e.type())) n++;
        }
        return n;
    }

    public int problemCount() {
        return entries.size() - readyCount();
    }

    private static void encode(RegistryFriendlyByteBuf buf, BatchPreviewPayload payload) {
        buf.writeBoolean(payload.list);
        buf.writeVarInt(payload.entries().size());
        for (PreviewEntry entry : payload.entries()) {
            buf.writeUtf(entry.label(), 256);
            buf.writeVarLong(entry.count());
            buf.writeUtf(entry.type(), 64);
            buf.writeVarLong(entry.maxAmount());
            buf.writeVarInt(entry.missing().size());
            for (Missing missing : entry.missing()) {
                buf.writeUtf(missing.label(), 256);
                buf.writeVarLong(missing.amount());
            }
            buf.writeVarInt(entry.craftKinds());
            buf.writeUtf(entry.detail(), 256);
        }
        buf.writeVarLong(payload.createdAt());
    }

    private static BatchPreviewPayload decode(RegistryFriendlyByteBuf buf) {
        boolean list = buf.readBoolean();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_ENTRIES) {
            throw new DecoderException("Invalid batch preview entry count: " + count);
        }
        List<PreviewEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String label = buf.readUtf(256);
            long amount = buf.readVarLong();
            String type = buf.readUtf(64);
            long maxAmount = buf.readVarLong();
            int missingCount = buf.readVarInt();
            if (missingCount < 0 || missingCount > MAX_MISSING) {
                throw new DecoderException("Invalid batch preview missing count: " + missingCount);
            }
            List<Missing> missing = new ArrayList<>(missingCount);
            for (int m = 0; m < missingCount; m++) {
                missing.add(new Missing(buf.readUtf(256), buf.readVarLong()));
            }
            int craftKinds = buf.readVarInt();
            String detail = buf.readUtf(256);
            entries.add(new PreviewEntry(label, amount, type, maxAmount,
                    List.copyOf(missing), craftKinds, detail));
        }
        return new BatchPreviewPayload(list, List.copyOf(entries), buf.readVarLong());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
