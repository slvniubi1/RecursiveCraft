package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * 合成清单的操作请求（0.10）。
 *
 * <p>一个包覆盖清单的全部动作，避免为每个按钮注册一条通道：</p>
 * <ul>
 *   <li>{@link Action#ADD}：把当前树的目标与数量加进清单（同物品覆盖数量）</li>
 *   <li>{@link Action#REMOVE}：按下标删除一项</li>
 *   <li>{@link Action#CLEAR}：清空</li>
 *   <li>{@link Action#OPEN}：请求清单树（打开 / 刷新）</li>
 *   <li>{@link Action#SUBMIT}：整体提交给 RS</li>
 * </ul>
 */
public record CraftListActionPayload(Action action, ItemStack target, int count, int index)
        implements CustomPacketPayload {

    public enum Action { ADD, REMOVE, CLEAR, OPEN, SUBMIT }

    public static final Type<CraftListActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(RecursiveCraft.MOD_ID, "craft_list_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CraftListActionPayload> CODEC =
            StreamCodec.of(CraftListActionPayload::encode, CraftListActionPayload::decode);

    private static final Action[] ACTIONS = Action.values();

    public static CraftListActionPayload add(ItemStack stack, int count) {
        return new CraftListActionPayload(Action.ADD, stack, count, -1);
    }

    public static CraftListActionPayload remove(int index) {
        return new CraftListActionPayload(Action.REMOVE, ItemStack.EMPTY, 0, index);
    }

    public static CraftListActionPayload open() {
        return new CraftListActionPayload(Action.OPEN, ItemStack.EMPTY, 0, -1);
    }

    public static CraftListActionPayload clear() {
        return new CraftListActionPayload(Action.CLEAR, ItemStack.EMPTY, 0, -1);
    }

    public static CraftListActionPayload submit() {
        return new CraftListActionPayload(Action.SUBMIT, ItemStack.EMPTY, 0, -1);
    }

    private static void encode(RegistryFriendlyByteBuf buf, CraftListActionPayload p) {
        buf.writeVarInt(p.action.ordinal());
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, p.target);
        buf.writeVarInt(p.count);
        buf.writeVarInt(p.index + 1);
    }

    private static CraftListActionPayload decode(RegistryFriendlyByteBuf buf) {
        int ordinal = buf.readVarInt();
        if (ordinal < 0 || ordinal >= ACTIONS.length) {
            throw new DecoderException("Invalid craft list action: " + ordinal);
        }
        ItemStack target = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        int count = buf.readVarInt();
        if (count < 0 || count > 1_000_000) {
            throw new DecoderException("Invalid craft list count: " + count);
        }
        int index = buf.readVarInt() - 1;
        return new CraftListActionPayload(ACTIONS[ordinal], target, count, index);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
