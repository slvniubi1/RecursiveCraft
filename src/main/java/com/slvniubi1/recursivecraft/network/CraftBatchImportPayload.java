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

/** 客户端把剪贴板里解析出的批次列表交给服务端合并（0.29）。 */
public record CraftBatchImportPayload(List<CraftBatches.Batch> batches)
        implements CustomPacketPayload {

    public static final Type<CraftBatchImportPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    RecursiveCraft.MOD_ID, "craft_batch_import"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CraftBatchImportPayload> CODEC =
            StreamCodec.of(CraftBatchImportPayload::encode, CraftBatchImportPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, CraftBatchImportPayload p) {
        int count = Math.min(p.batches().size(), CraftBatches.MAX_BATCHES);
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            CraftBatches.Batch batch = p.batches().get(i);
            buf.writeUtf(batch.name(), CraftBatches.MAX_NAME);
            int items = Math.min(batch.items().size(), CraftList.MAX_ITEMS);
            buf.writeVarInt(items);
            for (int j = 0; j < items; j++) {
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, batch.items().get(j));
            }
        }
    }

    private static CraftBatchImportPayload decode(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > CraftBatches.MAX_BATCHES) {
            throw new DecoderException("Invalid craft batch import count: " + count);
        }
        List<CraftBatches.Batch> batches = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String name = buf.readUtf(CraftBatches.MAX_NAME);
            int items = buf.readVarInt();
            if (items < 0 || items > CraftList.MAX_ITEMS) {
                throw new DecoderException("Invalid craft batch import item count: " + items);
            }
            List<ItemStack> stacks = new ArrayList<>(items);
            for (int j = 0; j < items; j++) {
                stacks.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
            }
            batches.add(new CraftBatches.Batch(name, List.copyOf(stacks)));
        }
        return new CraftBatchImportPayload(List.copyOf(batches));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
