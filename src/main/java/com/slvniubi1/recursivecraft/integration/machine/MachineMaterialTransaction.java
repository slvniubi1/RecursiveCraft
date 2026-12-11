package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Transaction boundary for moving one exact ingredient stack from external
 * storage into a machine input slot.
 *
 * <p>This class deliberately knows nothing about Refined Storage internals.
 * A storage adapter must implement the source contract using the public API
 * available in the supported RS version. All methods are synchronous and
 * must be invoked on the logical server thread.</p>
 *
 * <p>The transaction never treats a planned ItemStack as a real item. It first
 * simulates extraction and destination acceptance, then extracts the real
 * stack, and finally inserts it. Partial failures are rolled back where the
 * adapter can prove that every item was restored. Otherwise the result carries
 * the remaining recovery stack and callers must stop the machine task.</p>
 */
public final class MachineMaterialTransaction {

    public enum Status {
        SUCCESS,
        INVALID_REQUEST,
        SOURCE_UNAVAILABLE,
        DESTINATION_BLOCKED,
        EXTRACTION_FAILED,
        ROLLED_BACK,
        RECOVERY_REQUIRED
    }

    /**
     * External storage contract.
     *
     * <p>extract returns the stack actually removed. restore returns the
     * un-restored remainder. Implementations must preserve item components.</p>
     */
    public interface Source {
        ItemStack simulateExtract(ItemStack requested);
        ItemStack extract(ItemStack requested);
        ItemStack restore(ItemStack stack);
    }

    /**
     * Machine input contract.
     *
     * <p>insert returns the unaccepted remainder. remove returns the stack
     * actually removed. Implementations must never fabricate items.</p>
     */
    public interface Destination {
        boolean canAccept(ItemStack stack);
        ItemStack insert(ItemStack stack);
        ItemStack remove(ItemStack expected);
    }

    public record Result(Status status, List<ItemStack> recoveryItems, String message) {
        public Result {
            if (status == null) status = Status.RECOVERY_REQUIRED;
            recoveryItems = copy(recoveryItems);
            message = message == null ? "" : message;
        }

        @Override
        public List<ItemStack> recoveryItems() {
            return copy(recoveryItems);
        }

        public boolean successful() {
            return status == Status.SUCCESS;
        }

        public boolean safeToContinue() {
            return status == Status.SUCCESS || status == Status.ROLLED_BACK;
        }
    }

    private MachineMaterialTransaction() {}

    /**
     * Transfer exactly one stack. A non-empty recoveryItems result means the
     * caller must stop and surface an explicit recovery warning; it must not
     * start native processing or report the task as successful.
     */
    public static Result transfer(Source source, Destination destination, ItemStack requested) {
        if (source == null || destination == null || requested == null || requested.isEmpty()
                || requested.getCount() > requested.getMaxStackSize()) {
            return result(Status.INVALID_REQUEST, List.of(), "投料请求无效");
        }

        ItemStack wanted = requested.copy();
        ItemStack simulated = safeCopy(source.simulateExtract(wanted.copy()));
        if (!sameExactStack(simulated, wanted)) {
            return result(Status.SOURCE_UNAVAILABLE, List.of(),
                    "外部库存无法按请求数量提供完全匹配的原料");
        }
        if (!destination.canAccept(wanted.copy())) {
            return result(Status.DESTINATION_BLOCKED, List.of(),
                    "机器输入槽无法完整接收本批原料");
        }

        ItemStack extracted = safeCopy(source.extract(wanted.copy()));
        if (extracted.isEmpty()) {
            return result(Status.EXTRACTION_FAILED, List.of(), "外部库存未能提取原料");
        }
        if (!sameExactStack(extracted, wanted)) {
            return restoreToSource(source, extracted,
                    "实际提取数量或物品数据与预检不一致");
        }

        ItemStack remainder = safeCopy(destination.insert(extracted.copy()));
        if (remainder.isEmpty()) {
            return result(Status.SUCCESS, List.of(), "真实原料已完整转入机器输入槽");
        }
        if (!sameItemAndComponents(remainder, wanted)
                || remainder.getCount() > wanted.getCount()) {
            return result(Status.RECOVERY_REQUIRED, List.of(remainder),
                    "机器返回了无法核对的未接收物品；已停止自动执行");
        }

        int acceptedCount = wanted.getCount() - remainder.getCount();
        if (acceptedCount <= 0) {
            return restoreToSource(source, remainder, "机器未接收原料，正在回滚");
        }

        ItemStack acceptedExpected = wanted.copy();
        acceptedExpected.setCount(acceptedCount);
        ItemStack removed = safeCopy(destination.remove(acceptedExpected.copy()));
        if (!sameExactStack(removed, acceptedExpected)) {
            List<ItemStack> recovery = new ArrayList<>();
            if (!remainder.isEmpty()) recovery.add(remainder);
            if (!removed.isEmpty()) recovery.add(removed);
            return result(Status.RECOVERY_REQUIRED, recovery,
                    "机器部分接收后无法完整取回；请人工核对机器槽位与恢复物品");
        }

        ItemStack toRestore = remainder.copy();
        toRestore.grow(removed.getCount());
        return restoreToSource(source, toRestore, "机器未能完整接收原料，已尝试回滚");
    }

    private static Result restoreToSource(Source source, ItemStack stack, String reason) {
        if (stack == null || stack.isEmpty()) {
            return result(Status.ROLLED_BACK, List.of(), reason + "；没有遗留物品");
        }
        ItemStack remainder;
        try {
            remainder = safeCopy(source.restore(stack.copy()));
        } catch (Throwable error) {
            remainder = stack.copy();
        }
        if (remainder.isEmpty()) {
            return result(Status.ROLLED_BACK, List.of(), reason + "；原料已完整返还");
        }
        return result(Status.RECOVERY_REQUIRED, List.of(remainder),
                reason + "；部分原料无法返还，必须停止任务并人工恢复");
    }

    private static boolean sameExactStack(ItemStack actual, ItemStack expected) {
        return sameItemAndComponents(actual, expected)
                && actual.getCount() == expected.getCount();
    }

    private static boolean sameItemAndComponents(ItemStack first, ItemStack second) {
        return first != null && second != null && !first.isEmpty() && !second.isEmpty()
                && ItemStack.isSameItemSameComponents(first, second);
    }

    private static ItemStack safeCopy(ItemStack stack) {
        return stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }

    private static List<ItemStack> copy(List<ItemStack> stacks) {
        if (stacks == null || stacks.isEmpty()) return List.of();
        List<ItemStack> result = new ArrayList<>(stacks.size());
        for (ItemStack stack : stacks) {
            if (stack != null && !stack.isEmpty()) result.add(stack.copy());
        }
        return List.copyOf(result);
    }

    private static Result result(Status status, List<ItemStack> recovery, String message) {
        return new Result(status, recovery, message);
    }

    private static final class TestSource implements Source {
        private final ItemStack template;
        private int count;
        private boolean partialExtract;
        private boolean refuseRestore;

        private TestSource(ItemStack template, int count) {
            this.template = template.copy();
            this.count = count;
        }

        @Override
        public ItemStack simulateExtract(ItemStack requested) {
            ItemStack result = template.copy();
            result.setCount(Math.min(count, requested.getCount()));
            return result;
        }

        @Override
        public ItemStack extract(ItemStack requested) {
            int amount = Math.min(count, requested.getCount());
            if (partialExtract && amount > 1) amount--;
            count -= amount;
            ItemStack result = template.copy();
            result.setCount(amount);
            return result;
        }

        @Override
        public ItemStack restore(ItemStack stack) {
            if (refuseRestore) return stack.copy();
            count += stack.getCount();
            return ItemStack.EMPTY;
        }
    }

    private static final class TestDestination implements Destination {
        private int count;
        private boolean blocked;
        private boolean partialInsert;

        @Override
        public boolean canAccept(ItemStack stack) {
            return !blocked;
        }

        @Override
        public ItemStack insert(ItemStack stack) {
            int accepted = partialInsert ? Math.max(0, stack.getCount() / 2) : stack.getCount();
            count += accepted;
            ItemStack remainder = stack.copy();
            remainder.shrink(accepted);
            return remainder;
        }

        @Override
        public ItemStack remove(ItemStack expected) {
            int removed = Math.min(count, expected.getCount());
            count -= removed;
            ItemStack result = expected.copy();
            result.setCount(removed);
            return result;
        }
    }

    /** Deterministic checks for success, preflight rejection and rollback paths. */
    public static boolean selfTest() {
        ItemStack iron = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 8);
        ItemStack ironCopy = iron.copy();
        ItemStack gold = new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, 8);
        ItemStack shortIron = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 7);
        boolean comparisons = sameExactStack(iron, ironCopy)
                && !sameExactStack(iron, gold)
                && !sameExactStack(iron, shortIron)
                && !sameItemAndComponents(ItemStack.EMPTY, iron)
                && transfer(null, null, iron).status() == Status.INVALID_REQUEST;

        TestSource successSource = new TestSource(iron, 8);
        TestDestination successDestination = new TestDestination();
        Result success = transfer(successSource, successDestination, iron);
        boolean successOk = success.status() == Status.SUCCESS
                && successSource.count == 0 && successDestination.count == 8;

        TestSource partialSource = new TestSource(iron, 8);
        partialSource.partialExtract = true;
        TestDestination unusedDestination = new TestDestination();
        Result partialExtraction = transfer(partialSource, unusedDestination, iron);
        boolean partialExtractionRolledBack = partialExtraction.status() == Status.ROLLED_BACK
                && partialSource.count == 8 && unusedDestination.count == 0;

        TestSource raceSource = new TestSource(iron, 8);
        TestDestination raceDestination = new TestDestination();
        raceDestination.partialInsert = true;
        Result partialInsertion = transfer(raceSource, raceDestination, iron);
        boolean partialInsertionRolledBack = partialInsertion.status() == Status.ROLLED_BACK
                && raceSource.count == 8 && raceDestination.count == 0;

        TestSource recoverySource = new TestSource(iron, 8);
        recoverySource.partialExtract = true;
        recoverySource.refuseRestore = true;
        Result recovery = transfer(recoverySource, new TestDestination(), iron);
        boolean recoveryRequired = recovery.status() == Status.RECOVERY_REQUIRED
                && !recovery.recoveryItems().isEmpty();

        TestSource blockedSource = new TestSource(iron, 8);
        TestDestination blockedDestination = new TestDestination();
        blockedDestination.blocked = true;
        Result blocked = transfer(blockedSource, blockedDestination, iron);
        boolean blockedBeforeExtraction = blocked.status() == Status.DESTINATION_BLOCKED
                && blockedSource.count == 8;

        return comparisons && successOk && partialExtractionRolledBack
                && partialInsertionRolledBack && recoveryRequired && blockedBeforeExtraction;
    }
}
