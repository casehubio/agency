package io.casehub.agency.orchestration.swarm;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class SwarmContextTest {

    @Test
    void concurrentOnMemberCompleted_noLostUpdates() throws Exception {
        var ctx = new SwarmContext();
        int threadCount = 50;
        var latch = new CountDownLatch(1);
        var allDone = new CountDownLatch(threadCount);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threadCount; i++) {
                final String agentId = "agent-" + i;
                executor.submit(() -> {
                    try {
                        latch.await();
                        ctx.onMemberCompleted(agentId);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        allDone.countDown();
                    }
                });
            }
            latch.countDown();
            allDone.await();
        }

        assertThat(ctx.completedMembers()).hasSize(threadCount);
        Set<String> unique = ConcurrentHashMap.newKeySet();
        unique.addAll(ctx.completedMembers());
        assertThat(unique).hasSize(threadCount);
    }
}
