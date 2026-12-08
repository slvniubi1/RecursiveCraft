package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import com.slvniubi1.recursivecraft.plan.CraftBatches;
import com.slvniubi1.recursivecraft.plan.CraftList;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** 服务端的合成清单批次库列表（0.28），每个批次带名字与整份目标。 */
public record CraftBatchListPayload(List<CraftBatches.Batch> batches)
        implements CustomPacketPayload {

    public static final Type<CraftBatchListPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    RecursiveCraft.MOD_ID, "craft_batches"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CraftBatchListPayload> CODEC =
            StreamCodec.of(CraftBatchListPayload::encode, CraftBatchListPayload::decode);

    public static CraftBatchListPayload of(java.util.Collection<CraftBatches.Batch> batches) {
        return new CraftBatchListPayload(List.copyOf(batches));
    }

    private static void encode(RegistryFriendlyByteBuf buf, CraftBatchListPayload p) {
        buf.writeVarInt(Math.min(p.batches().size(), CraftBatches.MAX_BATCHES));
        for (int i = 0; i < p.batches().size() && i < CraftBatches.MAX_BATCHES; i++) {
            CraftBatches.Batch batch = p.batches().get(i);
            buf.writeUtf(batch.name(), CraftBatches.MAX_NAME);
            buf.writeVarInt(Math.min(batch.items().size(), CraftList.MAX_ITEMS));
            for (int j = 0; j < batch.items().size() && j < CraftList.MAX_ITEMS; j++) {
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, batch.items().get(j));
            }
        }
    }

    private static CraftBatchListPayload decode(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > CraftBatches.MAX_BATCHES) {
            throw new DecoderException("Invalid craft batch count: " + count);
        }
        List<CraftBatches.Batch> batches = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String name = buf.readUtf(CraftBatches.MAX_NAME);
            int items = buf.readVarInt();
            if (items < 0 || items > CraftList.MAX_ITEMS) {
                throw new DecoderException("Invalid craft batch item count: " + items);
            }
            List<ItemStack> stacks = new ArrayList<>(items);
            for (int j = 0; j < items; j++) {
                stacks.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
            }
            batches.add(new CraftBatches.Batch(name, List.copyOf(stacks)));
        }
        return new CraftBatchListPayload(List.copyOf(batches));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
