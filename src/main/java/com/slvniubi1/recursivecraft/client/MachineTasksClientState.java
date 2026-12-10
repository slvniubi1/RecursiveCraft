package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.MachineTasksPayload;

/** 客户端最近一次机器任务快照；UI 后续阶段从这里读取。 */
public final class MachineTasksClientState {
    private static MachineTasksPayload latest = new MachineTasksPayload(java.util.List.of());
    private MachineTasksClientState() {}
    public static void update(MachineTasksPayload payload) {
        latest = payload == null ? new MachineTasksPayload(java.util.List.of()) : payload;
    }
    public static MachineTasksPayload latest() { return latest; }
}
