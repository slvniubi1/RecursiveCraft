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
 * 客户端 → 服务端：请求某个物品（或整份清单）的合成树。
 *
 * <p>入口是 RS 网格界面里的按钮/快捷键，玩家不需要输入任何命令。</p>
 *
 * <p>0.11 起请求可以带两样额外信息：</p>
 * <ul>
 *   <li>{@code list}：按玩家清单重新出树（而不是单个目标）；</li>
 *   <li>{@code choices}：手动指定的配方（物品 + 配方 id）。改数量、下钻、刷新时
 *       原样带回，玩家换过的配方不会被重置成默认最优解。</li>
 * </ul>
 *
 * <p>0.13 增加 {@code aggregate}：把当前网格网络与附近其它网络合并计算。
 * 它只影响规划，不影响提交目标。</p>
 */
public record RequestCraftTreePayload(ItemStack target, int count, boolean list,
                                      boolean aggregate, List<Choice> choices)
        implements CustomPacketPayload {

    public static final Type<RequestCraftTreePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "request_craft_tree"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestCraftTreePayload> CODEC =
            StreamCodec.of(RequestCraftTreePayload::encode, RequestCraftTreePayload::decode);

    /** 一条手动配方选择：物品 -> 配方注册 id */
    public record Choice(ItemStack item, String recipeId) {}

    private static final int MAX_CHOICES = 128;

    /** 从 RS 网格打开单个物品（无强制配方、不聚合） */
    public RequestCraftTreePayload(ItemStack target, int count) {
        this(target, count, false, false, List.of());
    }

    /** 兼容 0.11/0.12 调用点：不聚合 */
    public RequestCraftTreePayload(ItemStack target, int count, boolean list, List<Choice> choices) {
        this(target, count, list, false, choices);
    }

    /** 按清单重新出树（target 为空），保留已有配方选择 */
    public static RequestCraftTreePayload ofList(List<Choice> choices) {
        return ofList(choices, false);
    }

    public static RequestCraftTreePayload ofList(List<Choice> choices, boolean aggregate) {
        return new RequestCraftTreePayload(ItemStack.EMPTY, 0, true, aggregate, choices);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static void encode(RegistryFriendlyByteBuf buf, RequestCraftTreePayload payload) {
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, payload.target);
        buf.writeVarInt(payload.count);
        buf.writeBoolean(payload.list);
        buf.writeBoolean(payload.aggregate);

        List<Choice> choices = payload.choices == null ? List.of() : payload.choices;
        buf.writeVarInt(choices.size());
        for (Choice choice : choices) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf,
                    choice.item() == null ? ItemStack.EMPTY : choice.item());
            buf.writeUtf(choice.recipeId(), 256);
        }
    }

    private static RequestCraftTreePayload decode(RegistryFriendlyByteBuf buf) {
        ItemStack target = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        int count = Math.max(0, Math.min(99999, buf.readVarInt()));
        boolean list = buf.readBoolean();
        boolean aggregate = buf.readBoolean();

        int size = buf.readVarInt();
        if (size < 0 || size > MAX_CHOICES) {
            throw new DecoderException("Invalid recipe choice size: " + size);
        }
        List<Choice> choices = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ItemStack item = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            choices.add(new Choice(item, buf.readUtf(256)));
        }
        return new RequestCraftTreePayload(target, count, list, aggregate, choices);
    }
}
