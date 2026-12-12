package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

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

    /** Bound per-transaction work and recovery bookkeeping. */
    private static final int MAX_TRANSFER_STACKS = 64;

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
     * un-restored remainder. Implementations must preserve item components.
     * If an implementation mutates storage and then throws, it must not guess
     * what was removed: the coordinator reports RECOVERY_REQUIRED and stops.</p>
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

        /**
         * Whether this destination addresses the same physical machine slot as
         * another destination. Identity is the default for custom adapters;
         * Container-backed adapters override this to catch duplicate wrappers.
         */
        default boolean sameTarget(Destination other) {
            return this == other;
        }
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
        try {
            ItemStack simulated = safeCopy(source.simulateExtract(wanted.copy()));
            if (!sameExactStack(simulated, wanted)) {
                return result(Status.SOURCE_UNAVAILABLE, List.of(),
                        "外部库存无法按请求数量提供完全匹配的原料");
            }
        } catch (Throwable error) {
            return result(Status.SOURCE_UNAVAILABLE, List.of(),
                    "单批库存预检接口异常，未执行真实提取");
        }
        try {
            if (!destination.canAccept(wanted.copy())) {
                return result(Status.DESTINATION_BLOCKED, List.of(),
                        "机器输入槽无法完整接收本批原料");
            }
        } catch (Throwable error) {
            return result(Status.DESTINATION_BLOCKED, List.of(),
                    "机器输入槽预检接口异常，未执行真实提取");
        }

        ItemStack extracted;
        try {
            extracted = safeCopy(source.extract(wanted.copy()));
        } catch (Throwable error) {
            // The source may have mutated storage before throwing. The caller
            // must stop: there is no reliable stack to restore automatically.
            return result(Status.RECOVERY_REQUIRED, List.of(),
                    "外部库存提取时发生异常，库存状态未知；请人工核对后再继续");
        }
        if (extracted.isEmpty()) {
            return result(Status.EXTRACTION_FAILED, List.of(), "外部库存未能提取原料");
        }
        if (!sameExactStack(extracted, wanted)) {
            return restoreToSource(source, extracted,
                    "实际提取数量或物品数据与预检不一致");
        }

        ItemStack remainder;
        try {
            remainder = safeCopy(destination.insert(extracted.copy()));
        } catch (Throwable error) {
            // The destination may have accepted an unknown portion before
            // throwing. Restoring the extracted stack could duplicate items.
            return result(Status.RECOVERY_REQUIRED, List.of(),
                    "机器输入时发生异常，目标槽接收数量未知；已停止自动回滚以避免复制物品");
        }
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
        ItemStack removed;
        try {
            removed = safeCopy(destination.remove(acceptedExpected.copy()));
        } catch (Throwable error) {
            return result(Status.RECOVERY_REQUIRED, List.of(remainder),
                    "机器部分接收后撤回操作发生异常，槽位状态未知；请人工核对");
        }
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

    /**
     * Transfer several exact stacks as one logical transaction. Each stack is
     * paired with its own destination (for example, distinct machine input
     * slots). Every source extraction is simulated before any real extraction.
     * If a later extraction or insertion fails, earlier destination writes are
     * removed in reverse order and all recovered items are returned to storage.
     */
    public static Result transferAll(Source source, List<? extends Destination> destinations,
                                     List<ItemStack> requestedStacks) {
        if (source == null || destinations == null || requestedStacks == null
                || requestedStacks.isEmpty() || destinations.size() != requestedStacks.size()
                || requestedStacks.size() > MAX_TRANSFER_STACKS) {
            return result(Status.INVALID_REQUEST, List.of(),
                    "多堆栈投料请求无效或超过单次事务堆栈上限（" + MAX_TRANSFER_STACKS + "）");
        }

        List<ItemStack> wanted = new ArrayList<>(requestedStacks.size());
        Set<Destination> uniqueDestinations =
                Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < requestedStacks.size(); i++) {
            ItemStack stack = requestedStacks.get(i);
            Destination destination = destinations.get(i);
            if (destination == null || stack == null || stack.isEmpty()
                    || stack.getCount() > stack.getMaxStackSize()) {
                return result(Status.INVALID_REQUEST, List.of(), "多堆栈投料包含无效项目");
            }
            // Each request represents a separately reserved machine input.
            // Reusing one destination object would let independent preflight
            // checks overbook the same slot before any real insertion occurs.
            boolean duplicateTarget = !uniqueDestinations.add(destination);
            if (!duplicateTarget) {
                for (Destination previous : uniqueDestinations) {
                    if (previous != destination
                            && (destination.sameTarget(previous) || previous.sameTarget(destination))) {
                        duplicateTarget = true;
                        break;
                    }
                }
            }
            if (duplicateTarget) {
                return result(Status.INVALID_REQUEST, List.of(),
                        "多个原料请求不能指向同一个机器物理输入槽");
            }
            wanted.add(stack.copy());
        }

        // Aggregate identical item+component requests before asking storage.
        // Repeated per-stack simulations can each report the same available
        // stock and falsely approve a combined request larger than inventory.
        List<ItemStack> aggregateRequests = new ArrayList<>();
        for (ItemStack stack : wanted) {
            ItemStack aggregate = null;
            for (ItemStack candidate : aggregateRequests) {
                if (sameItemAndComponents(candidate, stack)) {
                    aggregate = candidate;
                    break;
                }
            }
            if (aggregate == null) {
                aggregateRequests.add(stack.copy());
            } else {
                long combined = (long) aggregate.getCount() + stack.getCount();
                if (combined > Integer.MAX_VALUE) {
                    return result(Status.INVALID_REQUEST, List.of(), "同类原料累计数量超出支持范围");
                }
                aggregate.setCount((int) combined);
            }
        }
        try {
            for (ItemStack aggregate : aggregateRequests) {
                if (!sameExactStack(safeCopy(source.simulateExtract(aggregate.copy())), aggregate)) {
                    return result(Status.SOURCE_UNAVAILABLE, List.of(),
                            "外部库存无法完整提供累计原料数量");
                }
            }
        } catch (Throwable error) {
            return result(Status.SOURCE_UNAVAILABLE, List.of(),
                    "批量库存预检接口异常，未提取任何原料");
        }
        try {
            for (int i = 0; i < wanted.size(); i++) {
                if (!destinations.get(i).canAccept(wanted.get(i).copy())) {
                    return result(Status.DESTINATION_BLOCKED, List.of(),
                            "机器无法预留第 " + (i + 1) + " 个输入位置");
                }
            }
        } catch (Throwable error) {
            return result(Status.DESTINATION_BLOCKED, List.of(),
                    "批量机器输入槽预检接口异常，未提取任何原料");
        }

        List<ItemStack> extracted = new ArrayList<>(wanted.size());
        for (int i = 0; i < wanted.size(); i++) {
            ItemStack actual;
            try {
                actual = safeCopy(source.extract(wanted.get(i).copy()));
            } catch (Throwable error) {
                // The source may have removed some or all of this stack before
                // throwing. Never restore the requested amount speculatively.
                return rollbackBatch(source, destinations, extracted, List.of(),
                        "第 " + (i + 1) + " 组原料提取时发生异常，当前库存状态未知", List.of(), true);
            }
            if (!sameExactStack(actual, wanted.get(i))) {
                if (!actual.isEmpty()) extracted.add(actual);
                return rollbackBatch(source, destinations, extracted, List.of(),
                        "第 " + (i + 1) + " 组原料实际提取异常");
            }
            extracted.add(actual);
        }

        List<Integer> insertedIndexes = new ArrayList<>();
        for (int i = 0; i < extracted.size(); i++) {
            ItemStack remainder;
            try {
                remainder = safeCopy(destinations.get(i).insert(extracted.get(i).copy()));
            } catch (Throwable error) {
                // insert may have accepted an unknown portion before throwing.
                // Exclude this stack from automatic restoration to prevent duplication.
                extracted.set(i, ItemStack.EMPTY);
                return rollbackBatch(source, destinations, extracted, insertedIndexes,
                        "第 " + (i + 1) + " 个输入位置投料时发生异常，目标槽状态未知", List.of(), true);
            }
            if (remainder.isEmpty()) {
                insertedIndexes.add(i);
                continue;
            }

            List<ItemStack> loose = new ArrayList<>();
            int accepted = wanted.get(i).getCount() - remainder.getCount();
            if (accepted > 0 && sameItemAndComponents(remainder, wanted.get(i))) {
                ItemStack acceptedStack = wanted.get(i).copy();
                acceptedStack.setCount(accepted);
                ItemStack removed;
                try {
                    removed = safeCopy(destinations.get(i).remove(acceptedStack.copy()));
                } catch (Throwable error) {
                    // The destination may have removed an unknown portion
                    // before throwing. Only the known unaccepted remainder
                    // can be restored automatically.
                    loose.add(remainder);
                    extracted.set(i, ItemStack.EMPTY);
                    return rollbackBatch(source, destinations, extracted, insertedIndexes,
                            "第 " + (i + 1) + " 个输入位置撤回时发生异常；目标槽状态未知",
                            loose, true);
                }
                if (!sameExactStack(removed, acceptedStack)) {
                    if (!removed.isEmpty()) loose.add(removed);
                    loose.add(remainder);
                    // The confirmed removed portion and remainder are now
                    // represented explicitly; exclude the original request
                    // from rollbackBatch to prevent a second restoration.
                    extracted.set(i, ItemStack.EMPTY);
                    return rollbackBatch(source, destinations, extracted, insertedIndexes,
                            "第 " + (i + 1) + " 个输入位置部分写入且无法完整撤销；请人工检查该输入位置",
                            loose, true);
                }
                // The accepted portion was removed from the destination and
                // must be returned together with the unaccepted remainder.
                loose.add(removed);
                loose.add(remainder);
            } else {
                // The destination's state is not fully known. Do not also add
                // the original extracted stack in rollbackBatch: that would
                // duplicate the reported remainder.
                loose.add(remainder);
                // A malformed remainder does not prove how much the target
                // accepted; do not report a clean rollback even if storage
                // accepts the returned stack.
            }
            // This stack is represented by the confirmed loose/remainder
            // items above. Exclude it from rollbackBatch's untouched-stack
            // pass so it cannot be restored a second time.
            extracted.set(i, ItemStack.EMPTY);
            boolean uncertainRemainder = !sameItemAndComponents(remainder, wanted.get(i))
                    || remainder.getCount() > wanted.get(i).getCount();
            return rollbackBatch(source, destinations, extracted, insertedIndexes,
                    "第 " + (i + 1) + " 个输入位置未能完整接收原料",
                    loose, uncertainRemainder);
        }
        return result(Status.SUCCESS, List.of(), "全部原料堆栈已完整转入机器");
    }

    private static Result rollbackBatch(Source source, List<? extends Destination> destinations,
                                        List<ItemStack> extracted, List<Integer> insertedIndexes,
                                        String reason) {
        return rollbackBatch(source, destinations, extracted, insertedIndexes, reason, List.of(), false);
    }

    private static Result rollbackBatch(Source source, List<? extends Destination> destinations,
                                        List<ItemStack> extracted, List<Integer> insertedIndexes,
                                        String reason, List<ItemStack> additionalItems) {
        return rollbackBatch(source, destinations, extracted, insertedIndexes, reason, additionalItems, false);
    }

    private static Result rollbackBatch(Source source, List<? extends Destination> destinations,
                                        List<ItemStack> extracted, List<Integer> insertedIndexes,
                                        String reason, List<ItemStack> additionalItems,
                                        boolean initiallyUncertain) {
        List<ItemStack> toRestore = new ArrayList<>();
        for (ItemStack stack : additionalItems) {
            if (stack != null && !stack.isEmpty()) toRestore.add(stack.copy());
        }
        java.util.Set<Integer> inserted = new java.util.HashSet<>(insertedIndexes);
        boolean destinationStateUncertain = initiallyUncertain;
        for (int i = extracted.size() - 1; i >= 0; i--) {
            if (!inserted.contains(i)) continue;
            ItemStack expected = extracted.get(i);
            ItemStack removed;
            try {
                removed = safeCopy(destinations.get(i).remove(expected.copy()));
            } catch (Throwable error) {
                removed = ItemStack.EMPTY;
            }
            if (!sameExactStack(removed, expected)) {
                // Only return items that the destination confirms it removed.
                // The remainder may still be inside the machine; adding the
                // expected stack here could duplicate those items.
                if (!removed.isEmpty()) toRestore.add(removed);
                if (!expected.isEmpty()) destinationStateUncertain = true;
            } else {
                toRestore.add(removed);
            }
        }
        for (int i = 0; i < extracted.size(); i++) {
            if (!inserted.contains(i)) toRestore.add(extracted.get(i).copy());
        }

        List<ItemStack> recovery = new ArrayList<>();
        boolean sourceStateUncertain = false;
        for (ItemStack stack : toRestore) {
            ItemStack remainder;
            try {
                ItemStack restored = source.restore(stack.copy());
                if (restored == null) {
                    sourceStateUncertain = true;
                    continue;
                }
                remainder = safeCopy(restored);
            } catch (Throwable error) {
                // restore may mutate storage before throwing. Do not assume the
                // original stack is still outstanding or automatically retry it.
                sourceStateUncertain = true;
                continue;
            }
            if (!validRestoreRemainder(remainder, stack)) {
                sourceStateUncertain = true;
                if (!remainder.isEmpty()) recovery.add(remainder);
                continue;
            }
            if (!remainder.isEmpty()) recovery.add(remainder);
        }
        if (recovery.isEmpty() && !destinationStateUncertain && !sourceStateUncertain) {
            return result(Status.ROLLED_BACK, List.of(), reason + "；所有已提取原料均已回滚");
        }
        return result(Status.RECOVERY_REQUIRED, recovery,
                reason + "；库存或机器状态无法完全核实，必须停止任务并人工恢复");
    }

    private static Result restoreToSource(Source source, ItemStack stack, String reason) {
        if (stack == null || stack.isEmpty()) {
            return result(Status.ROLLED_BACK, List.of(), reason + "；没有遗留物品");
        }
        ItemStack remainder;
        try {
            ItemStack restored = source.restore(stack.copy());
            if (restored == null) {
                return result(Status.RECOVERY_REQUIRED, List.of(),
                        reason + "；库存返还接口返回 null，实际入库数量未知，请人工核对");
            }
            remainder = safeCopy(restored);
        } catch (Throwable error) {
            // The source may have accepted items before throwing. Retrying the
            // original stack could duplicate them, so report uncertainty only.
            return result(Status.RECOVERY_REQUIRED, List.of(),
                    reason + "；库存返还时发生异常，实际入库数量未知，请人工核对");
        }
        if (!validRestoreRemainder(remainder, stack)) {
            return result(Status.RECOVERY_REQUIRED,
                    remainder.isEmpty() ? List.of() : List.of(remainder),
                    reason + "；库存返回了不匹配或超额的未恢复物品，请人工核对");
        }
        if (remainder.isEmpty()) {
            return result(Status.ROLLED_BACK, List.of(), reason + "；原料已完整返还");
        }
        return result(Status.RECOVERY_REQUIRED, List.of(remainder),
                reason + "；部分原料无法返还，必须停止任务并人工恢复");
    }

    private static boolean validRestoreRemainder(ItemStack remainder, ItemStack offered) {
        return remainder.isEmpty()
                || (sameItemAndComponents(remainder, offered)
                && remainder.getCount() <= offered.getCount());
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
        if (stacks.size() > MAX_TRANSFER_STACKS) {
            throw new IllegalArgumentException("事务恢复物品超过安全堆栈上限");
        }
        List<ItemStack> result = new ArrayList<>(stacks.size());
        for (ItemStack stack : stacks) {
            // Recovery items are an accounting record: silently skipping a null
            // entry could make a failed rollback look like a complete recovery.
            if (stack == null) {
                throw new IllegalArgumentException("事务恢复物品包含 null 堆栈");
            }
            if (!stack.isEmpty()) result.add(stack.copy());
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
        private boolean throwOnExtract;
        private int extractsBeforeThrow = -1;
        private boolean throwOnRestore;
        private boolean wrongRestoreItem;
        private boolean excessiveRestore;
        private boolean nullRestore;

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
            if (throwOnExtract || (extractsBeforeThrow >= 0 && extractsBeforeThrow-- == 0)) {
                if (count > 0) count--;
                throw new IllegalStateException("simulated extraction failure");
            }
            int amount = Math.min(count, requested.getCount());
            if (partialExtract && amount > 1) amount--;
            count -= amount;
            ItemStack result = template.copy();
            result.setCount(amount);
            return result;
        }

        @Override
        public ItemStack restore(ItemStack stack) {
            if (throwOnRestore) throw new IllegalStateException("simulated restore failure");
            if (nullRestore) return null;
            if (wrongRestoreItem) return new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, stack.getCount());
            if (excessiveRestore) {
                ItemStack excessive = stack.copy();
                excessive.grow(1);
                return excessive;
            }
            if (refuseRestore || !sameItemAndComponents(stack, template)) return stack.copy();
            count += stack.getCount();
            return ItemStack.EMPTY;
        }
    }

    private static class TestDestination implements Destination {
        private int count;
        private boolean blocked;
        private boolean partialInsert;
        private boolean throwOnInsert;
        private boolean partialRemove;
        private boolean wrongRemove;
        private boolean throwOnRemove;
        private boolean throwAfterPartialRemove;
        private final List<String> removalOrder;
        private final String removalLabel;

        private TestDestination() {
            this(null, "");
        }

        private TestDestination(List<String> removalOrder, String removalLabel) {
            this.removalOrder = removalOrder;
            this.removalLabel = removalLabel;
        }

        @Override
        public boolean canAccept(ItemStack stack) {
            return !blocked;
        }

        @Override
        public ItemStack insert(ItemStack stack) {
            if (throwOnInsert) {
                int acceptedBeforeFailure = Math.max(1, stack.getCount() / 2);
                count += acceptedBeforeFailure;
                throw new IllegalStateException("simulated insertion failure");
            }
            int accepted = partialInsert ? Math.max(0, stack.getCount() / 2) : stack.getCount();
            count += accepted;
            ItemStack remainder = stack.copy();
            remainder.shrink(accepted);
            return remainder;
        }

        @Override
        public ItemStack remove(ItemStack expected) {
            if (removalOrder != null) removalOrder.add(removalLabel);
            if (throwOnRemove) throw new IllegalStateException("simulated removal failure");
            if (throwAfterPartialRemove) {
                int changed = Math.min(count, Math.max(1, expected.getCount() / 2));
                count -= changed;
                throw new IllegalStateException("simulated removal failure after partial mutation");
            }
            int removed = Math.min(count, expected.getCount());
            if (partialRemove && removed > 1) removed--;
            count -= removed;
            ItemStack result = expected.copy();
            result.setCount(removed);
            if (wrongRemove) result = new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, removed);
            return result;
        }
    }

    /** Deterministic checks for success, preflight rejection and rollback paths. */
    public static boolean selfTest() {
        ItemStack iron = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 8);
        ItemStack ironCopy = iron.copy();
        ItemStack gold = new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, 8);
        ItemStack shortIron = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 7);
        TestSource invalidRequestSource = new TestSource(iron, 8);
        TestDestination invalidRequestDestination = new TestDestination();
        ItemStack oversizedRequest = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT,
                net.minecraft.world.item.Items.IRON_INGOT.getDefaultInstance().getMaxStackSize() + 1);
        boolean invalidRequestsRejectedWithoutMutation =
                transfer(invalidRequestSource, invalidRequestDestination, ItemStack.EMPTY).status()
                        == Status.INVALID_REQUEST
                && transfer(invalidRequestSource, invalidRequestDestination, oversizedRequest).status()
                        == Status.INVALID_REQUEST
                && invalidRequestSource.count == 8 && invalidRequestDestination.count == 0;
        boolean comparisons = sameExactStack(iron, ironCopy)
                && !sameExactStack(iron, gold)
                && !sameExactStack(iron, shortIron)
                && !sameItemAndComponents(ItemStack.EMPTY, iron)
                && transfer(null, null, iron).status() == Status.INVALID_REQUEST
                && invalidRequestsRejectedWithoutMutation;

        TestSource successSource = new TestSource(iron, 8);
        TestDestination successDestination = new TestDestination();
        Result success = transfer(successSource, successDestination, iron);
        boolean successOk = success.status() == Status.SUCCESS
                && successSource.count == 0 && successDestination.count == 8;

        Source singlePreflightThrow = new Source() {
            @Override public ItemStack simulateExtract(ItemStack requested) {
                throw new IllegalStateException("simulated preflight failure");
            }
            @Override public ItemStack extract(ItemStack requested) {
                throw new AssertionError("extract must not run after preflight failure");
            }
            @Override public ItemStack restore(ItemStack stack) { return stack.copy(); }
        };
        Result singlePreflightThrowResult = transfer(singlePreflightThrow, new TestDestination(), iron);
        boolean singlePreflightThrowSafe =
                singlePreflightThrowResult.status() == Status.SOURCE_UNAVAILABLE;
        TestSource destinationPreflightSource = new TestSource(iron, 8);
        Destination destinationPreflightThrow = new Destination() {
            @Override public boolean canAccept(ItemStack stack) {
                throw new IllegalStateException("simulated slot preflight failure");
            }
            @Override public ItemStack insert(ItemStack stack) {
                throw new AssertionError("insert must not run after slot preflight failure");
            }
            @Override public ItemStack remove(ItemStack expected) { return ItemStack.EMPTY; }
        };
        Result destinationPreflightResult = transfer(destinationPreflightSource,
                destinationPreflightThrow, iron);
        boolean destinationPreflightThrowSafe =
                destinationPreflightResult.status() == Status.DESTINATION_BLOCKED
                && destinationPreflightSource.count == 8;

        Source singleExtractThrow = new Source() {
            @Override public ItemStack simulateExtract(ItemStack requested) { return requested.copy(); }
            @Override public ItemStack extract(ItemStack requested) {
                throw new IllegalStateException("simulated extraction failure");
            }
            @Override public ItemStack restore(ItemStack stack) { return ItemStack.EMPTY; }
        };
        Result singleExtractThrowResult = transfer(singleExtractThrow, new TestDestination(), iron);
        boolean singleExtractThrowSafe =
                singleExtractThrowResult.status() == Status.RECOVERY_REQUIRED
                && !singleExtractThrowResult.safeToContinue();

        TestSource singleInsertThrowSource = new TestSource(iron, 8);
        Destination singleInsertThrow = new Destination() {
            @Override public boolean canAccept(ItemStack stack) { return true; }
            @Override public ItemStack insert(ItemStack stack) {
                throw new IllegalStateException("simulated insertion failure");
            }
            @Override public ItemStack remove(ItemStack expected) { return ItemStack.EMPTY; }
        };
        Result singleInsertThrowResult = transfer(singleInsertThrowSource, singleInsertThrow, iron);
        boolean singleInsertThrowSafe =
                singleInsertThrowResult.status() == Status.RECOVERY_REQUIRED
                && singleInsertThrowSource.count == 0
                && !singleInsertThrowResult.safeToContinue();

        TestSource singleRemoveThrowSource = new TestSource(iron, 8);
        Destination singleRemoveThrow = new Destination() {
            @Override public boolean canAccept(ItemStack stack) { return true; }
            @Override public ItemStack insert(ItemStack stack) {
                ItemStack remainder = stack.copy();
                remainder.shrink(stack.getCount() / 2);
                return remainder;
            }
            @Override public ItemStack remove(ItemStack expected) {
                throw new IllegalStateException("simulated removal failure");
            }
        };
        Result singleRemoveThrowResult = transfer(singleRemoveThrowSource, singleRemoveThrow, iron);
        boolean singleRemoveThrowSafe =
                singleRemoveThrowResult.status() == Status.RECOVERY_REQUIRED
                && !singleRemoveThrowResult.safeToContinue();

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
        TestSource nullRestoreSource = new TestSource(iron, 8);
        nullRestoreSource.partialExtract = true;
        nullRestoreSource.nullRestore = true;
        Result nullRestoreResult = transfer(nullRestoreSource, new TestDestination(), iron);
        boolean nullRestoreRequiresRecovery = nullRestoreResult.status() == Status.RECOVERY_REQUIRED
                && !nullRestoreResult.safeToContinue();
        TestSource batchNullRestoreSource = new TestSource(iron, 16);
        batchNullRestoreSource.partialExtract = true;
        batchNullRestoreSource.nullRestore = true;
        Result batchNullRestoreResult = transferAll(batchNullRestoreSource,
                List.of(new TestDestination(), new TestDestination()), List.of(iron, iron));
        boolean batchNullRestoreRequiresRecovery =
                batchNullRestoreResult.status() == Status.RECOVERY_REQUIRED
                && !batchNullRestoreResult.safeToContinue();

        TestSource blockedSource = new TestSource(iron, 8);
        TestDestination blockedDestination = new TestDestination();
        blockedDestination.blocked = true;
        Result blocked = transfer(blockedSource, blockedDestination, iron);
        boolean blockedBeforeExtraction = blocked.status() == Status.DESTINATION_BLOCKED
                && blockedSource.count == 8;

        TestSource batchSource = new TestSource(iron, 16);
        TestDestination batchFirst = new TestDestination();
        TestDestination batchSecond = new TestDestination();
        Result batchSuccess = transferAll(batchSource, List.of(batchFirst, batchSecond),
                List.of(iron, iron));
        boolean batchSuccessOk = batchSuccess.status() == Status.SUCCESS
                && batchSource.count == 0 && batchFirst.count == 8 && batchSecond.count == 8;

        TestSource mixedBatchIronSource = new TestSource(iron, 8);
        TestSource mixedBatchGoldSource = new TestSource(gold, 8);
        Source mixedBatchSource = new Source() {
            @Override public ItemStack simulateExtract(ItemStack requested) {
                TestSource selected = sameItemAndComponents(requested, iron)
                        ? mixedBatchIronSource : mixedBatchGoldSource;
                return selected.simulateExtract(requested);
            }
            @Override public ItemStack extract(ItemStack requested) {
                TestSource selected = sameItemAndComponents(requested, iron)
                        ? mixedBatchIronSource : mixedBatchGoldSource;
                return selected.extract(requested);
            }
            @Override public ItemStack restore(ItemStack stack) {
                TestSource selected = sameItemAndComponents(stack, iron)
                        ? mixedBatchIronSource : mixedBatchGoldSource;
                return selected.restore(stack);
            }
        };
        ItemStack[] mixedFirstSlot = {ItemStack.EMPTY};
        ItemStack[] mixedSecondSlot = {ItemStack.EMPTY};
        // Use explicit destinations because each slot must retain its own item identity.
        Destination mixedFirstDestination = new Destination() {
            @Override public boolean canAccept(ItemStack stack) { return mixedFirstSlot[0].isEmpty(); }
            @Override public ItemStack insert(ItemStack stack) {
                mixedFirstSlot[0] = stack.copy();
                return ItemStack.EMPTY;
            }
            @Override public ItemStack remove(ItemStack expected) {
                if (!sameExactStack(mixedFirstSlot[0], expected)) return ItemStack.EMPTY;
                ItemStack removed = mixedFirstSlot[0];
                mixedFirstSlot[0] = ItemStack.EMPTY;
                return removed;
            }
        };
        Destination mixedSecondDestination = new Destination() {
            @Override public boolean canAccept(ItemStack stack) { return mixedSecondSlot[0].isEmpty(); }
            @Override public ItemStack insert(ItemStack stack) {
                mixedSecondSlot[0] = stack.copy();
                return ItemStack.EMPTY;
            }
            @Override public ItemStack remove(ItemStack expected) {
                if (!sameExactStack(mixedSecondSlot[0], expected)) return ItemStack.EMPTY;
                ItemStack removed = mixedSecondSlot[0];
                mixedSecondSlot[0] = ItemStack.EMPTY;
                return removed;
            }
        };
        Result mixedBatchSuccess = transferAll(mixedBatchSource,
                List.of(mixedFirstDestination, mixedSecondDestination), List.of(iron, gold));
        boolean mixedBatchSuccessOk = mixedBatchSuccess.status() == Status.SUCCESS
                && mixedBatchIronSource.count == 0 && mixedBatchGoldSource.count == 0
                && sameExactStack(mixedFirstSlot[0], iron) && sameExactStack(mixedSecondSlot[0], gold);

        // A later mixed-item slot may reject part of its stack. The transaction
        // must undo that partial write first, then undo earlier slots in reverse
        // order, restoring each item type to its own backing inventory.
        TestSource mixedRollbackIronSource = new TestSource(iron, 8);
        TestSource mixedRollbackGoldSource = new TestSource(gold, 8);
        Source mixedRollbackSource = new Source() {
            @Override public ItemStack simulateExtract(ItemStack requested) {
                TestSource selected = sameItemAndComponents(requested, iron)
                        ? mixedRollbackIronSource : mixedRollbackGoldSource;
                return selected.simulateExtract(requested);
            }
            @Override public ItemStack extract(ItemStack requested) {
                TestSource selected = sameItemAndComponents(requested, iron)
                        ? mixedRollbackIronSource : mixedRollbackGoldSource;
                return selected.extract(requested);
            }
            @Override public ItemStack restore(ItemStack stack) {
                TestSource selected = sameItemAndComponents(stack, iron)
                        ? mixedRollbackIronSource : mixedRollbackGoldSource;
                return selected.restore(stack);
            }
        };
        ItemStack[] mixedRollbackIronSlot = {ItemStack.EMPTY};
        ItemStack[] mixedRollbackGoldSlot = {ItemStack.EMPTY};
        Destination mixedRollbackIronDestination = new Destination() {
            @Override public boolean canAccept(ItemStack stack) { return mixedRollbackIronSlot[0].isEmpty(); }
            @Override public ItemStack insert(ItemStack stack) {
                mixedRollbackIronSlot[0] = stack.copy();
                return ItemStack.EMPTY;
            }
            @Override public ItemStack remove(ItemStack expected) {
                if (!sameExactStack(mixedRollbackIronSlot[0], expected)) return ItemStack.EMPTY;
                ItemStack removed = mixedRollbackIronSlot[0];
                mixedRollbackIronSlot[0] = ItemStack.EMPTY;
                return removed;
            }
        };
        Destination mixedRollbackGoldDestination = new Destination() {
            @Override public boolean canAccept(ItemStack stack) { return mixedRollbackGoldSlot[0].isEmpty(); }
            @Override public ItemStack insert(ItemStack stack) {
                mixedRollbackGoldSlot[0] = stack.copy();
                mixedRollbackGoldSlot[0].setCount(stack.getCount() / 2);
                ItemStack remainder = stack.copy();
                remainder.shrink(mixedRollbackGoldSlot[0].getCount());
                return remainder;
            }
            @Override public ItemStack remove(ItemStack expected) {
                if (!sameExactStack(mixedRollbackGoldSlot[0], expected)) return ItemStack.EMPTY;
                ItemStack removed = mixedRollbackGoldSlot[0];
                mixedRollbackGoldSlot[0] = ItemStack.EMPTY;
                return removed;
            }
        };
        Result mixedBatchRollback = transferAll(mixedRollbackSource,
                List.of(mixedRollbackIronDestination, mixedRollbackGoldDestination), List.of(iron, gold));
        boolean mixedBatchRollbackOk = mixedBatchRollback.status() == Status.ROLLED_BACK
                && mixedRollbackIronSource.count == 8 && mixedRollbackGoldSource.count == 8
                && mixedRollbackIronSlot[0].isEmpty() && mixedRollbackGoldSlot[0].isEmpty()
                && mixedBatchRollback.recoveryItems().isEmpty();

        TestSource batchRollbackSource = new TestSource(iron, 16);
        List<String> batchRollbackOrder = new ArrayList<>();
        TestDestination batchRollbackFirst = new TestDestination(batchRollbackOrder, "first");
        TestDestination batchRollbackSecond = new TestDestination(batchRollbackOrder, "second");
        batchRollbackSecond.partialInsert = true;
        Result batchRollback = transferAll(batchRollbackSource,
                List.of(batchRollbackFirst, batchRollbackSecond), List.of(iron, iron));
        boolean batchRollbackOk = batchRollback.status() == Status.ROLLED_BACK
                && batchRollbackSource.count == 16
                && batchRollbackFirst.count == 0 && batchRollbackSecond.count == 0
                && batchRollbackOrder.equals(List.of("second", "first"));

        TestSource batchPreflightSource = new TestSource(iron, 16);
        TestDestination batchPreflightFirst = new TestDestination();
        TestDestination batchPreflightSecond = new TestDestination();
        batchPreflightSecond.blocked = true;
        Result batchPreflight = transferAll(batchPreflightSource,
                List.of(batchPreflightFirst, batchPreflightSecond), List.of(iron, iron));
        boolean batchPreflightOk = batchPreflight.status() == Status.DESTINATION_BLOCKED
                && batchPreflightSource.count == 16 && batchPreflightFirst.count == 0;

        List<Destination> oversizedDestinations = new ArrayList<>();
        List<ItemStack> oversizedRequests = new ArrayList<>();
        for (int i = 0; i <= MAX_TRANSFER_STACKS; i++) {
            oversizedDestinations.add(new TestDestination());
            oversizedRequests.add(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 1));
        }
        TestSource oversizedSource = new TestSource(iron, 8);
        Result oversizedBatch = transferAll(oversizedSource, oversizedDestinations, oversizedRequests);
        boolean oversizedBatchRejected = oversizedBatch.status() == Status.INVALID_REQUEST
                && oversizedSource.count == 8;

        TestSource duplicateDestinationSource = new TestSource(iron, 16);
        TestDestination duplicateDestination = new TestDestination();
        Result duplicateDestinationResult = transferAll(duplicateDestinationSource,
                List.of(duplicateDestination, duplicateDestination), List.of(iron, iron));
        boolean duplicateDestinationRejected =
                duplicateDestinationResult.status() == Status.INVALID_REQUEST
                && duplicateDestinationSource.count == 16
                && duplicateDestination.count == 0;

        TestSource nullBatchTargetSource = new TestSource(iron, 16);
        Result nullBatchTarget = transferAll(nullBatchTargetSource,
                java.util.Arrays.asList(new TestDestination(), null), List.of(iron, iron));
        boolean nullBatchTargetRejected = nullBatchTarget.status() == Status.INVALID_REQUEST
                && nullBatchTargetSource.count == 16;

        // Different wrapper objects may still address the same physical Container slot.
        net.minecraft.world.SimpleContainer duplicateSlotContainer =
                new net.minecraft.world.SimpleContainer(3);
        Destination duplicateSlotA = new ContainerMachineInputDestination(duplicateSlotContainer, 0);
        Destination duplicateSlotB = new ContainerMachineInputDestination(duplicateSlotContainer, 0);
        TestSource duplicatePhysicalSlotSource = new TestSource(iron, 16);
        Result duplicatePhysicalSlot = transferAll(duplicatePhysicalSlotSource,
                List.of(duplicateSlotA, duplicateSlotB), List.of(iron, iron));
        boolean duplicatePhysicalSlotRejected =
                duplicatePhysicalSlot.status() == Status.INVALID_REQUEST
                && duplicatePhysicalSlotSource.count == 16
                && duplicateSlotContainer.getItem(0).isEmpty();

        // Custom adapters may implement sameTarget asymmetrically; the coordinator
        // must check both directions before extracting any source material.
        TestSource asymmetricAliasSource = new TestSource(iron, 16);
        Destination asymmetricAliasB = new TestDestination();
        Destination asymmetricAliasA = new TestDestination() {
            @Override public boolean sameTarget(Destination other) {
                return other == asymmetricAliasB;
            }
        };
        Result asymmetricAlias = transferAll(asymmetricAliasSource,
                List.of(asymmetricAliasA, asymmetricAliasB), List.of(iron, iron));
        boolean asymmetricAliasRejected = asymmetricAlias.status() == Status.INVALID_REQUEST
                && asymmetricAliasSource.count == 16;

        TestSource aggregateShortSource = new TestSource(iron, 8);
        Result aggregateShort = transferAll(aggregateShortSource,
                List.of(new TestDestination(), new TestDestination()), List.of(iron, iron));
        boolean aggregateShortRejected = aggregateShort.status() == Status.SOURCE_UNAVAILABLE
                && aggregateShortSource.count == 8;

        ItemStack namedIron = iron.copy();
        namedIron.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                net.minecraft.network.chat.Component.literal("Batch component test"));
        TestSource componentBatchSource = new TestSource(namedIron, 16);
        ItemStack[] componentFirstSlot = {ItemStack.EMPTY};
        ItemStack[] componentSecondSlot = {ItemStack.EMPTY};
        Destination componentBatchFirst = new Destination() {
            @Override public boolean canAccept(ItemStack stack) { return componentFirstSlot[0].isEmpty(); }
            @Override public ItemStack insert(ItemStack stack) {
                componentFirstSlot[0] = stack.copy();
                return ItemStack.EMPTY;
            }
            @Override public ItemStack remove(ItemStack expected) {
                if (!sameExactStack(componentFirstSlot[0], expected)) return ItemStack.EMPTY;
                ItemStack removed = componentFirstSlot[0];
                componentFirstSlot[0] = ItemStack.EMPTY;
                return removed;
            }
        };
        Destination componentBatchSecond = new Destination() {
            @Override public boolean canAccept(ItemStack stack) { return componentSecondSlot[0].isEmpty(); }
            @Override public ItemStack insert(ItemStack stack) {
                componentSecondSlot[0] = stack.copy();
                return ItemStack.EMPTY;
            }
            @Override public ItemStack remove(ItemStack expected) {
                if (!sameExactStack(componentSecondSlot[0], expected)) return ItemStack.EMPTY;
                ItemStack removed = componentSecondSlot[0];
                componentSecondSlot[0] = ItemStack.EMPTY;
                return removed;
            }
        };
        Result componentBatch = transferAll(componentBatchSource,
                List.of(componentBatchFirst, componentBatchSecond), List.of(namedIron, namedIron));
        boolean componentBatchPreserved = componentBatch.status() == Status.SUCCESS
                && componentBatchSource.count == 0
                && sameExactStack(componentFirstSlot[0], namedIron)
                && sameExactStack(componentSecondSlot[0], namedIron);

        TestSource extractThrowSource = new TestSource(iron, 16);
        extractThrowSource.throwOnExtract = true;
        Result extractThrow = transferAll(extractThrowSource,
                List.of(new TestDestination(), new TestDestination()), List.of(iron, iron));
        boolean extractThrowSafe = extractThrow.status() == Status.RECOVERY_REQUIRED
                && extractThrowSource.count == 15;

        TestSource insertThrowSource = new TestSource(iron, 16);
        TestDestination insertThrowFirst = new TestDestination();
        TestDestination insertThrowSecond = new TestDestination();
        insertThrowFirst.throwOnInsert = true;
        Result insertThrow = transferAll(insertThrowSource,
                List.of(insertThrowFirst, insertThrowSecond), List.of(iron, iron));
        boolean insertThrowSafe = insertThrow.status() == Status.RECOVERY_REQUIRED
                && insertThrowSource.count == 8 && insertThrowFirst.count == 4
                && insertThrowSecond.count == 0;

        TestSource partialRemoveSource = new TestSource(iron, 16);
        TestDestination partialRemoveFirst = new TestDestination();
        TestDestination partialRemoveSecond = new TestDestination();
        partialRemoveSecond.partialInsert = true;
        partialRemoveSecond.partialRemove = true;
        Result partialRemove = transferAll(partialRemoveSource,
                List.of(partialRemoveFirst, partialRemoveSecond), List.of(iron, iron));
        boolean partialRemoveRequiresRecovery = partialRemove.status() == Status.RECOVERY_REQUIRED
                && partialRemoveSource.count == 15 && partialRemoveSecond.count == 1;


        TestSource secondExtractThrowSource = new TestSource(iron, 16);
        secondExtractThrowSource.extractsBeforeThrow = 1;
        Result secondExtractThrow = transferAll(secondExtractThrowSource,
                List.of(new TestDestination(), new TestDestination()), List.of(iron, iron));
        boolean secondExtractThrowSafe = secondExtractThrow.status() == Status.RECOVERY_REQUIRED
                && secondExtractThrowSource.count == 15;

        TestSource wrongRemoveSource = new TestSource(iron, 16);
        TestDestination wrongRemoveFirst = new TestDestination();
        TestDestination wrongRemoveSecond = new TestDestination();
        wrongRemoveSecond.partialInsert = true;
        wrongRemoveSecond.wrongRemove = true;
        Result wrongRemove = transferAll(wrongRemoveSource,
                List.of(wrongRemoveFirst, wrongRemoveSecond), List.of(iron, iron));
        boolean wrongRemoveRequiresRecovery = wrongRemove.status() == Status.RECOVERY_REQUIRED
                && wrongRemoveSource.count == 12 && wrongRemoveFirst.count == 0
                && wrongRemoveSecond.count == 0 && wrongRemove.recoveryItems().size() == 1
                && wrongRemove.recoveryItems().getFirst().getItem() == net.minecraft.world.item.Items.GOLD_INGOT
                && wrongRemove.recoveryItems().getFirst().getCount() == 4;

        TestSource wrongRestoreSource = new TestSource(iron, 8);
        wrongRestoreSource.partialExtract = true;
        wrongRestoreSource.wrongRestoreItem = true;
        Result wrongRestore = transfer(wrongRestoreSource, new TestDestination(), iron);
        boolean wrongRestoreRequiresRecovery = wrongRestore.status() == Status.RECOVERY_REQUIRED
                && wrongRestore.recoveryItems().size() == 1
                && wrongRestore.recoveryItems().getFirst().getItem() == net.minecraft.world.item.Items.GOLD_INGOT;

        TestSource excessiveRestoreSource = new TestSource(iron, 8);
        excessiveRestoreSource.partialExtract = true;
        excessiveRestoreSource.excessiveRestore = true;
        Result excessiveRestore = transfer(excessiveRestoreSource, new TestDestination(), iron);
        boolean excessiveRestoreRequiresRecovery = excessiveRestore.status() == Status.RECOVERY_REQUIRED
                && excessiveRestore.recoveryItems().size() == 1
                && excessiveRestore.recoveryItems().getFirst().getCount() == 8;

        TestSource restoreThrowSource = new TestSource(iron, 16);
        TestDestination restoreThrowFirst = new TestDestination();
        TestDestination restoreThrowSecond = new TestDestination();
        restoreThrowSecond.partialInsert = true;
        restoreThrowSource.throwOnRestore = true;
        Result restoreThrow = transferAll(restoreThrowSource,
                List.of(restoreThrowFirst, restoreThrowSecond), List.of(iron, iron));
        boolean restoreThrowRequiresRecovery = restoreThrow.status() == Status.RECOVERY_REQUIRED
                && restoreThrow.recoveryItems().isEmpty()
                && !restoreThrow.safeToContinue();

        TestSource removeThrowSource = new TestSource(iron, 16);
        TestDestination removeThrowFirst = new TestDestination();
        TestDestination removeThrowSecond = new TestDestination();
        removeThrowSecond.partialInsert = true;
        removeThrowSecond.throwOnRemove = true;
        Result removeThrow = transferAll(removeThrowSource,
                List.of(removeThrowFirst, removeThrowSecond), List.of(iron, iron));
        boolean removeThrowRequiresRecovery = removeThrow.status() == Status.RECOVERY_REQUIRED
                && removeThrowSecond.count == 4 && removeThrowSource.count == 12;

        TestSource partialMutationRemoveSource = new TestSource(iron, 16);
        TestDestination partialMutationFirst = new TestDestination();
        TestDestination partialMutationSecond = new TestDestination();
        partialMutationSecond.partialInsert = true;
        partialMutationSecond.throwAfterPartialRemove = true;
        Result partialMutationRemove = transferAll(partialMutationRemoveSource,
                List.of(partialMutationFirst, partialMutationSecond), List.of(iron, iron));
        boolean partialMutationRemoveRequiresRecovery =
                partialMutationRemove.status() == Status.RECOVERY_REQUIRED
                && partialMutationSecond.count == 2 && partialMutationRemoveSource.count == 12;

        boolean allChecks = comparisons && successOk && singlePreflightThrowSafe
                && singleExtractThrowSafe && singleInsertThrowSafe && singleRemoveThrowSafe
                && partialExtractionRolledBack && partialInsertionRolledBack
                && recoveryRequired && blockedBeforeExtraction && batchSuccessOk
                && mixedBatchSuccessOk && mixedBatchRollbackOk && batchRollbackOk
                && batchPreflightOk && duplicateDestinationRejected && duplicatePhysicalSlotRejected
                && asymmetricAliasRejected && oversizedBatchRejected && aggregateShortRejected
                && componentBatchPreserved && extractThrowSafe && insertThrowSafe
                && partialRemoveRequiresRecovery && secondExtractThrowSafe
                && wrongRemoveRequiresRecovery && wrongRestoreRequiresRecovery
                && excessiveRestoreRequiresRecovery && restoreThrowRequiresRecovery
                && removeThrowRequiresRecovery && partialMutationRemoveRequiresRecovery
                && destinationPreflightThrowSafe && nullRestoreRequiresRecovery
                && batchNullRestoreRequiresRecovery && nullBatchTargetRejected;
        if (!allChecks) {
            System.out.println("[RCC] machine material transaction checks: "
                    + "comparisons=" + comparisons + ", success=" + successOk
                    + ", singlePreflightThrow=" + singlePreflightThrowSafe
                    + ", singleExtractThrow=" + singleExtractThrowSafe
                    + ", singleInsertThrow=" + singleInsertThrowSafe
                    + ", singleRemoveThrow=" + singleRemoveThrowSafe
                    + ", partialExtraction=" + partialExtractionRolledBack
                    + ", partialInsertion=" + partialInsertionRolledBack
                    + ", recovery=" + recoveryRequired + ", blocked=" + blockedBeforeExtraction
                    + ", batchSuccess=" + batchSuccessOk + ", mixedBatchSuccess=" + mixedBatchSuccessOk
                    + ", mixedBatchRollback=" + mixedBatchRollbackOk
                    + ", batchRollback=" + batchRollbackOk
                    + ", batchPreflight=" + batchPreflightOk + ", duplicateDestination=" + duplicateDestinationRejected
                    + ", duplicatePhysicalSlot=" + duplicatePhysicalSlotRejected
                    + ", asymmetricAlias=" + asymmetricAliasRejected
                    + ", oversizedBatch=" + oversizedBatchRejected + ", aggregateShort=" + aggregateShortRejected
                    + ", componentBatchPreserved=" + componentBatchPreserved
                    + ", extractThrow=" + extractThrowSafe + ", insertThrow=" + insertThrowSafe
                    + ", partialRemove=" + partialRemoveRequiresRecovery
                    + ", secondExtractThrow=" + secondExtractThrowSafe
                    + ", wrongRemove=" + wrongRemoveRequiresRecovery + "(status=" + wrongRemove.status() + ", source=" + wrongRemoveSource.count + ", first=" + wrongRemoveFirst.count + ", second=" + wrongRemoveSecond.count + ")"
                    + ", wrongRestore=" + wrongRestoreRequiresRecovery
                    + ", excessiveRestore=" + excessiveRestoreRequiresRecovery
                    + ", restoreThrow=" + restoreThrowRequiresRecovery
                    + ", removeThrow=" + removeThrowRequiresRecovery
                    + ", partialMutationRemove=" + partialMutationRemoveRequiresRecovery
                    + ", destinationPreflightThrow=" + destinationPreflightThrowSafe
                    + ", nullRestore=" + nullRestoreRequiresRecovery
                    + ", batchNullRestore=" + batchNullRestoreRequiresRecovery);
        }
        return allChecks;

        /* return comparisons && successOk && partialExtractionRolledBack
                && partialInsertionRolledBack && recoveryRequired && blockedBeforeExtraction
                && batchSuccessOk && batchRollbackOk && batchPreflightOk
                && aggregateShortRejected && componentBatchPreserved
                && extractThrowSafe && insertThrowSafe
                && partialRemoveRequiresRecovery && secondExtractThrowSafe
                && wrongRemoveRequiresRecovery && restoreThrowRequiresRecovery
                && removeThrowRequiresRecovery; */
    }
}
