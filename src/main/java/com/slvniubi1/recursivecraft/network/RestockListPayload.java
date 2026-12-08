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

/** S2C（0.22）：服务端的补料清单列表。 */
public record RestockListPayload(List<Entry> entries) implements CustomPacketPayload {

    public record Entry(ItemStack stack, int needed, boolean done, String hint) {}

    public static final Type<RestockListPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "restock_list"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RestockListPayload> CODEC =
            StreamCodec.of(RestockListPayload::encode, RestockListPayload::decode);

    public static RestockListPayload of(List<RestockList.Entry> entries) {
        List<Entry> out = new ArrayList<>(entries.size());
        for (RestockList.Entry entry : entries) {
            out.add(new Entry(entry.stack().copy(), entry.needed(), entry.done(), entry.hint()));
        }
        return new RestockListPayload(List.copyOf(out));
    }

    private static void encode(RegistryFriendlyByteBuf buf, RestockListPayload payload) {
        buf.writeVarInt(Math.min(payload.entries().size(), RestockList.MAX_ITEMS));
        for (int i = 0; i < payload.entries().size() && i < RestockList.MAX_ITEMS; i++) {
            Entry entry = payload.entries().get(i);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, entry.stack());
            buf.writeVarInt(entry.needed());
            buf.writeBoolean(entry.done());
            buf.writeUtf(entry.hint() == null ? "" : entry.hint(), 256);
        }
    }

    private static RestockListPayload decode(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > RestockList.MAX_ITEMS) {
            throw new DecoderException("Invalid restock list size: " + count);
        }
        List<Entry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ItemStack stack = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            int needed = Math.max(0, Math.min(RestockList.MAX_COUNT, buf.readVarInt()));
            entries.add(new Entry(stack, needed, buf.readBoolean(), buf.readUtf(256)));
        }
        return new RestockListPayload(List.copyOf(entries));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
