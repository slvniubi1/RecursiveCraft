package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import com.slvniubi1.recursivecraft.plan.RecipeComparison;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 服务端 → 客户端：几条候选配方并排对比的数据（0.12）。
 *
 * <p>每条方案带完整的基础材料清单（递归到底、不计库存）、工作站次数与燃料、
 * 合成/手搓步数。客户端只负责排版，不再做任何计算。</p>
 */
public record RecipeComparisonPayload(ItemStack target, int count, String stockLabel,
                                      String currentId, List<RecipeComparison.Option> options)
        implements CustomPacketPayload {

    public static final Type<RecipeComparisonPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "recipe_comparison"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RecipeComparisonPayload> CODEC =
            StreamCodec.of(RecipeComparisonPayload::encode, RecipeComparisonPayload::decode);

    private static final int MAX_OPTIONS = 8;
    private static final int MAX_BASES = 32;
    private static final int MAX_STATIONS = 16;

    public static RecipeComparisonPayload from(RecipeComparison.Result result) {
        return new RecipeComparisonPayload(result.target().copy(), result.count(),
                result.stockLabel(), result.currentId(), result.options());
    }

    public boolean switchable() {
        return options.size() > 1;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static void encode(RegistryFriendlyByteBuf buf, RecipeComparisonPayload payload) {
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, payload.target);
        buf.writeVarInt(payload.count);
        buf.writeUtf(payload.stockLabel);
        buf.writeUtf(payload.currentId(), 256);

        buf.writeVarInt(payload.options.size());
        for (RecipeComparison.Option option : payload.options) {
            buf.writeUtf(option.id(), 256);
            ComponentSerialization.STREAM_CODEC.encode(buf, option.label());
            buf.writeVarInt(option.perCraft());

            List<RecipeComparison.Base> bases = option.bases() == null ? List.of() : option.bases();
            buf.writeVarInt(bases.size());
            for (RecipeComparison.Base base : bases) {
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, base.stack());
                buf.writeVarLong(base.amount());
            }

            List<RecipeComparison.Station> stations =
                    option.stations() == null ? List.of() : option.stations();
            buf.writeVarInt(stations.size());
            for (RecipeComparison.Station station : stations) {
                buf.writeUtf(station.name());
                buf.writeVarLong(station.crafts());
                buf.writeUtf(station.fuel());
            }

            buf.writeVarInt(option.craftSteps());
            buf.writeVarInt(option.manualSteps());
            buf.writeVarLong(option.totalCrafts());
            buf.writeVarLong(option.baseUnits());
            buf.writeBoolean(option.best());
            buf.writeBoolean(option.current());
        }
    }

    private static RecipeComparisonPayload decode(RegistryFriendlyByteBuf buf) {
        ItemStack target = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        int count = Math.max(0, Math.min(99_999, buf.readVarInt()));
        String stockLabel = buf.readUtf();
        String currentId = buf.readUtf(256);

        int optionCount = checkSize(buf.readVarInt(), "options", MAX_OPTIONS);
        List<RecipeComparison.Option> options = new ArrayList<>(optionCount);
        for (int i = 0; i < optionCount; i++) {
            String id = buf.readUtf(256);
            var label = ComponentSerialization.STREAM_CODEC.decode(buf);
            int perCraft = buf.readVarInt();

            int baseCount = checkSize(buf.readVarInt(), "bases", MAX_BASES);
            List<RecipeComparison.Base> bases = new ArrayList<>(baseCount);
            for (int b = 0; b < baseCount; b++) {
                ItemStack stack = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
                bases.add(new RecipeComparison.Base(stack, buf.readVarLong()));
            }

            int stationCount = checkSize(buf.readVarInt(), "stations", MAX_STATIONS);
            List<RecipeComparison.Station> stations = new ArrayList<>(stationCount);
            for (int s = 0; s < stationCount; s++) {
                stations.add(new RecipeComparison.Station(buf.readUtf(),
                        buf.readVarLong(), buf.readUtf()));
            }

            int craftSteps = buf.readVarInt();
            int manualSteps = buf.readVarInt();
            long totalCrafts = buf.readVarLong();
            long baseUnits = buf.readVarLong();
            boolean best = buf.readBoolean();
            boolean current = buf.readBoolean();
            options.add(new RecipeComparison.Option(id, label, perCraft, bases, stations,
                    craftSteps, manualSteps, totalCrafts, baseUnits, best, current));
        }

        return new RecipeComparisonPayload(target, count, stockLabel, currentId, options);
    }

    private static int checkSize(int size, String what, int max) {
        if (size < 0 || size > max) {
            throw new DecoderException("Invalid recipe comparison " + what + " size: " + size);
        }
        return size;
    }
}
