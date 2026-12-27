package com.wallrunner.client.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.*;

class FourModeLoopbackIntegrationTest {

    @Test
    void singleAuthorityAndDedicatedClientReconcileOverLoopback() {
        SinglePlayerSession single = new SinglePlayerSession("p1", new Player("p1", "Local"), 42L);
        single.start();
        Queue<GameCommand> wireIn = new ConcurrentLinkedQueue<>();
        SessionNetworkBridge bridge = new SessionNetworkBridge() {
            @Override public void sendInput(GameCommand command) { wireIn.add(command.withPlayerId("p1")); }
            @Override public void sendState(GameSnapshot snapshot, Map<String, Long> inputAcks) {}
        };
        DedicatedSession dedicated = new DedicatedSession("p1", new Player("p1", "Local"), bridge, true, 42L);
        dedicated.start();

        dedicated.submitInput(dedicated.createCommand("start"));
        double dt = 1.0 / 120.0;
        for (int i = 0; i < 180; i++) {
            while (!wireIn.isEmpty()) single.submitInput(wireIn.poll());
            single.tick(dt);
            GameSnapshot auth = single.getSnapshot();
            dedicated.offerAuthoritativeState(auth.toGameState(), auth.tick(), Map.of("p1", 0L));
            dedicated.tick(dt);
        }
        assertEquals("playing", dedicated.getSnapshot().phase());
        assertNotSame(single.getSnapshot(), dedicated.getSnapshot());
        single.close();
        dedicated.close();
    }

    private record Published(GameSnapshot snapshot, Map<String, Long> acks) {}

    @Test
    void relayHostAndGuestLoopbackTransferCommandsAcksAndSnapshots() {
        Player hostTemplate = new Player("host", "Host");
        Player guestTemplate = new Player("guest", "Guest");
        Queue<GameCommand> guestToHost = new ConcurrentLinkedQueue<>();
        Queue<Published> hostToGuest = new ConcurrentLinkedQueue<>();

        SessionNetworkBridge hostBridge = new SessionNetworkBridge() {
            @Override public void sendInput(GameCommand command) { fail("房主本地不向上发 input"); }
            @Override public void sendState(GameSnapshot snapshot, Map<String, Long> inputAcks) {
                hostToGuest.add(new Published(snapshot, Map.copyOf(inputAcks)));
            }
        };
        SessionNetworkBridge guestBridge = new SessionNetworkBridge() {
            @Override public void sendInput(GameCommand command) { guestToHost.add(command); }
            @Override public void sendState(GameSnapshot snapshot, Map<String, Long> inputAcks) {}
        };

        RelayHostSession host = new RelayHostSession("host", hostTemplate, 7L, 5.0, 10, hostBridge);
        RelayGuestSession guest = new RelayGuestSession("guest", guestTemplate, guestBridge, true, 7L);
        host.start();
        guest.start();
        host.offerPlayerJoined(guestTemplate);
        host.submitInput(host.createCommand("start"));

        double dt = 1.0 / 120.0;
        double lastDeliveredGuestY = 0.0;
        for (int i = 0; i < 300; i++) {
            while (!hostToGuest.isEmpty()) {
                Published p = hostToGuest.poll();
                guest.offerAuthoritativeState(p.snapshot().toGameState(), p.snapshot().tick(), p.acks());
                lastDeliveredGuestY = p.snapshot().players().get("guest").y();
            }
            if (i == 30 || i == 80 || i == 130) guest.submitInput(guest.createCommand("jump"));
            guest.tick(dt);
            while (!guestToHost.isEmpty()) host.offerRelayInput(guestToHost.poll());
            host.tick(dt);
        }

        assertTrue(host.getSnapshot().players().containsKey("guest"));
        assertNotNull(host.getSimulation().getInputAcks().get("guest"), "房主确认访客输入序列");
        assertEquals(lastDeliveredGuestY, guest.getSnapshot().players().get("guest").y(), 1e-6,
                "确认完成后访客本地位置与权威快照一致");

        host.close();
        guest.close();
    }
}
