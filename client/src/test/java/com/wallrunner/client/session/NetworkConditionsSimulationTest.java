package com.wallrunner.client.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.session.GameSimulation;
import com.wallrunner.shared.snapshot.GameSnapshot;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 纯虚拟时钟网络仿真（无真实 sleep，结果可重复）。
 * RTT 为往返时延；每条链路的单向基础延迟 = RTT / 2。
 */
class NetworkConditionsSimulationTest {

    private record OutPacket(long deliverAtNanos, GameCommand command) {}
    private record AuthMsg(GameSnapshot snapshot, Map<String, Long> acks) {}
    private record InPacket(long deliverAtNanos, AuthMsg message) {}

    @Test
    void fiftyHundredTwoHundredMsRttJitterDuplicatesOutageAndReconnectConverge() {
        runScenario(50, false, false, false, 11L);
        runScenario(100, false, false, false, 12L);
        runScenario(200, false, false, false, 13L);
        runScenario(100, true, true, false, 14L);
        runScenario(200, true, true, true, 15L);
    }

    private void runScenario(int rttMs, boolean jitter, boolean duplicates, boolean temporaryOutage, long seed) {
        final long frameNanos = 8_333_333L; // ~120Hz
        final double dtSeconds = frameNanos / 1_000_000_000.0;
        long[] clock = {0L};
        Random random = new Random(seed);
        double baseOneWaySec = rttMs / 2000.0;
        double maxJitterSec = jitter ? Math.min(0.015, rttMs * 0.0002) : 0.0;

        GameState initial = new GameState();
        initial.getPlayers().put("p1", new Player("p1", "Local"));
        GameSimulation server = GameSimulation.createSeeded(initial, seed + 1000, dtSeconds, true);
        server.start();
        server.submitTask(world -> world.setPhase("playing"));
        server.tick(dtSeconds);

        PriorityQueue<OutPacket> outbound = new PriorityQueue<>(java.util.Comparator.comparingLong(OutPacket::deliverAtNanos));
        PriorityQueue<InPacket> inbound = new PriorityQueue<>(java.util.Comparator.comparingLong(InPacket::deliverAtNanos));

        double[] rttStats = {0, 0, 0, 0}; // sumOut, outCount, sumIn, inCount
        int[] networkFlags = {0, 0}; // linkDown[0], linkDown[1] unused
        SessionNetworkBridge bridge = new SessionNetworkBridge() {
            @Override public void sendInput(GameCommand command) {
                boolean down = networkFlags[0] != 0;
                double delay = Math.max(0.001, baseOneWaySec + (random.nextDouble() * 2 - 1) * maxJitterSec);
                long deliverAt = clock[0] + (long) (delay * 1_000_000_000L);
                if (!down) {
                    outbound.add(new OutPacket(deliverAt, command));
                    rttStats[0] += delay;
                    rttStats[1]++;
                    if (duplicates && command.sequence() % 4 == 0) {
                        outbound.add(new OutPacket(deliverAt + 3_000_000L, command));
                    }
                }
            }
            @Override public void sendState(GameSnapshot snapshot, Map<String, Long> inputAcks) {}
        };

        DedicatedSession client = new DedicatedSession("p1", new Player("p1", "Local"), bridge, () -> true, () -> clock[0], seed);
        client.start();
        long prevClientTick = -1;
        int maxHistory = 0;
        int maxInterp = 0;
        double lastDeliveredAuthY = 0.0;
        long resetFrame = temporaryOutage ? 252 : -1; // t = 2.1s
        int totalFrames = 600; // 5s 虚拟时间

        for (int frame = 0; frame < totalFrames; frame++) {
            double simSeconds = frame * dtSeconds;
            boolean linkDown = temporaryOutage && simSeconds >= 1.5 && simSeconds < 2.1;
            networkFlags[0] = linkDown ? 1 : 0;

            // 模拟链路中断期间投递事件被取消/丢弃：清理到期的未送达包模拟链路恢复前已积压包丢弃策略
            if (linkDown) {
                outbound.removeIf(p -> p.deliverAtNanos() <= clock[0] + 50_000_000L);
                inbound.removeIf(p -> p.deliverAtNanos() <= clock[0] + 50_000_000L);
            }

            while (!outbound.isEmpty() && outbound.peek().deliverAtNanos() <= clock[0]) {
                server.trySubmitInput(outbound.poll().command());
            }
            server.tick(dtSeconds);

            if (frame % 2 == 0) {
                double delay = Math.max(0.001, baseOneWaySec + (random.nextDouble() * 2 - 1) * maxJitterSec);
                long deliverAt = clock[0] + (long) (delay * 1_000_000_000L);
                GameSnapshot snap = server.getSnapshot();
                Map<String, Long> acks = server.getInputAcks();
                if (!linkDown) {
                    inbound.add(new InPacket(deliverAt, new AuthMsg(snap, acks)));
                    rttStats[2] += delay;
                    rttStats[3]++;
                    if (duplicates && frame % 30 == 0) {
                        inbound.add(new InPacket(deliverAt + 5_000_000L, new AuthMsg(snap, acks)));
                    }
                }
            }

            while (!inbound.isEmpty() && inbound.peek().deliverAtNanos() <= clock[0]) {
                InPacket packet = inbound.poll();
                AuthMsg msg = packet.message();
                client.offerAuthoritativeState(msg.snapshot().toGameState(), msg.snapshot().tick(), msg.acks());
                lastDeliveredAuthY = msg.snapshot().players().containsKey("p1")
                        ? msg.snapshot().players().get("p1").y() : lastDeliveredAuthY;
            }

            if (frame == resetFrame) { client.resetAuthoritativeHistory(); prevClientTick = -1L; }

            if (frame % 25 == 0 && frame <= 300 && frame != resetFrame) {
                client.submitInput(new GameCommand("p1", "jump", frame + 1L, (long) (simSeconds * 1000)));
            }

            client.tick(dtSeconds);
            assertTrue(client.getSnapshot().tick() >= prevClientTick, "客户端已应用快照 tick 不得倒退");
            prevClientTick = client.getSnapshot().tick();
            maxHistory = Math.max(maxHistory, client.getPendingInputHistorySize());
            maxInterp = Math.max(maxInterp, client.getInterpolatorHistorySize());
            assertTrue(maxHistory <= 120);
            assertTrue(maxInterp <= 30);
            clock[0] += frameNanos;
        }

        // 再空跑 1 秒确保在途包与确认全部收敛
        for (int extra = 0; extra < 120; extra++) {
            while (!outbound.isEmpty() && outbound.peek().deliverAtNanos() <= clock[0]) server.trySubmitInput(outbound.poll().command());
            server.tick(dtSeconds);
            if (extra % 2 == 0) {
                GameSnapshot s = server.getSnapshot();
                inbound.add(new InPacket(clock[0] + (long) (baseOneWaySec * 1e9), new AuthMsg(s, server.getInputAcks())));
            }
            while (!inbound.isEmpty() && inbound.peek().deliverAtNanos() <= clock[0]) {
                InPacket packet = inbound.poll();
                client.offerAuthoritativeState(packet.message().snapshot().toGameState(),
                        packet.message().snapshot().tick(), packet.message().acks());
                lastDeliveredAuthY = packet.message().snapshot().players().get("p1").y();
            }
            client.tick(dtSeconds);
            clock[0] += frameNanos;
        }

        double meanRttMs = ((rttStats[0] / Math.max(1, rttStats[1])) + (rttStats[2] / Math.max(1, rttStats[3]))) * 1000.0;
        double finalClientY = client.getSnapshot().players().get("p1").y();
        double residualToLatestAuth = Math.abs(finalClientY - lastDeliveredAuthY);
        System.out.printf(java.util.Locale.ROOT,
                "[NET] targetRttMs=%d meanSimulatedRttMs=%.1f jitter=%b duplicates=%b outage=%b maxHistory=%d maxInterp=%d residualY=%.4f%n",
                rttMs, meanRttMs, jitter, duplicates, temporaryOutage, maxHistory, maxInterp, residualToLatestAuth);

        assertEquals(0, client.getPendingInputHistorySize(), "静置后所有输入均已确认并从历史移除");
        assertTrue(residualToLatestAuth < 1e-6, "确认完成且重放清空后本地预测位置收敛到最新权威位置");
        assertTrue(client.getInterpolatorHistorySize() <= 30);
        client.close();
        server.close();
    }
}
