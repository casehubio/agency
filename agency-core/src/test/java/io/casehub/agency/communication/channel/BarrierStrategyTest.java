package io.casehub.agency.communication.channel;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.agency.core.FailurePolicy;
import io.casehub.agency.core.RoutingCandidate;
import io.casehub.agency.orchestration.activation.OnExplicitDispatch;
import io.casehub.agency.orchestration.aggregation.PassThrough;
import io.casehub.agency.orchestration.decomposition.IdentityDecomposition;
import io.casehub.agency.orchestration.execution.AgentInvoker;
import io.casehub.agency.orchestration.execution.ExecutionModel;
import io.casehub.agency.orchestration.execution.ExecutionResult;
import io.casehub.agency.orchestration.routing.FirstMatchRouting;
import io.casehub.agency.orchestration.termination.MaxIterationsTermination;
import io.casehub.platform.api.identity.ActorType;
import io.casehub.qhorus.api.channel.ChannelSemantic;
import io.casehub.qhorus.api.message.MessageDispatch;
import io.casehub.qhorus.api.message.MessageDispatcher;
import io.casehub.qhorus.api.message.MessageType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class BarrierStrategyTest {

    @Test
    void invokesAllAgentsAndDispatchesToBarrierChannel() {
        var dispatcher = mock(MessageDispatcher.class);
        var agent1 = AgentRef.external("worker-1", (Object ctx) ->
                CompletableFuture.completedFuture(AgentResult.success(null, "done-1")));
        var agent2 = AgentRef.external("worker-2", (Object ctx) ->
                CompletableFuture.completedFuture(AgentResult.success(null, "done-2")));

        var strategy = new ChannelExecutionStrategy.Barrier<String>(
                AgentInvoker.defaultInvoker(), resultToDispatchBuilder());
        var binding = new ChannelBinding(UUID.randomUUID(), ChannelSemantic.BARRIER);
        var model = buildModel(agent1, agent2);

        var result = strategy.run(binding, model, "sync", dispatcher)
                .await().indefinitely();

        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        verify(dispatcher, times(2)).dispatch(any(MessageDispatch.class));
    }

    @Test
    void senderMatchesAgentName() {
        var dispatcher = mock(MessageDispatcher.class);
        var agent = AgentRef.external("barrier-agent", (Object ctx) ->
                CompletableFuture.completedFuture(AgentResult.success(null, "ready")));

        var strategy = new ChannelExecutionStrategy.Barrier<String>(
                AgentInvoker.defaultInvoker(), resultToDispatchBuilder());
        var binding = new ChannelBinding(UUID.randomUUID(), ChannelSemantic.BARRIER);
        var model = buildModel(agent);

        strategy.run(binding, model, "go", dispatcher).await().indefinitely();

        var captor = org.mockito.ArgumentCaptor.forClass(MessageDispatch.class);
        verify(dispatcher).dispatch(captor.capture());
        assertThat(captor.getValue().sender()).isEqualTo("barrier-agent");
        assertThat(captor.getValue().channelId()).isEqualTo(binding.channelId());
    }

    @Test
    void timeoutProducesTimeoutResultForSlowAgent() {
        var dispatcher = mock(MessageDispatcher.class);
        var slow = AgentRef.external("slow", (Object ctx) -> {
            var future = new CompletableFuture<AgentResult>();
            new Thread(() -> {
                try {new CountDownLatch(1).await(5, TimeUnit.SECONDS);} catch (InterruptedException ignored) {}
                future.complete(AgentResult.success(null, "late"));
            }).start();
            return future;
        });
        var fast = AgentRef.external("fast", (Object ctx) ->
                                                     CompletableFuture.completedFuture(AgentResult.success(null, "ok")));

        var strategy = new ChannelExecutionStrategy.Barrier<String>(
                AgentInvoker.defaultInvoker(), resultToDispatchBuilder(),
                java.time.Duration.ofMillis(100));
        var binding = new ChannelBinding(UUID.randomUUID(), ChannelSemantic.BARRIER);
        var model   = buildModel(slow, fast);

        var result = (ExecutionResult.Completed) strategy.run(binding, model, "go", dispatcher)
                                                         .await().indefinitely();

        @SuppressWarnings("unchecked")
        var results = (List<AgentResult>) result.result();
        assertThat(results).hasSize(2);
        assertThat(results.get(0).status()).isEqualTo(AgentResult.AgentResultStatus.TIMEOUT);
        assertThat(results.get(1).status()).isEqualTo(AgentResult.AgentResultStatus.SUCCESS);
    }

    @Test
    void barrier_invokesInParallelAndDispatchesAfterAll() {
        var dispatched = new java.util.ArrayList<String>();
        var allInvoked = new java.util.concurrent.CountDownLatch(1);
        var dispatcher = mock(MessageDispatcher.class);
        org.mockito.Mockito.doAnswer(inv -> {
            MessageDispatch d = inv.getArgument(0);
            dispatched.add(d.sender());
            return mock(io.casehub.qhorus.api.message.DispatchResult.class);
        }).when(dispatcher).dispatch(org.mockito.ArgumentMatchers.any(MessageDispatch.class));

        var latch = new java.util.concurrent.CountDownLatch(1);

        // Agent 1 waits for latch — only succeeds if agent 2 runs concurrently
        var agent1 = AgentRef.external("waiter", (Object ctx) -> {
            var future = new java.util.concurrent.CompletableFuture<AgentResult>();
            Thread.startVirtualThread(() -> {
                try {
                    if (!latch.await(2, java.util.concurrent.TimeUnit.SECONDS)) {
                        future.complete(AgentResult.failure(null, "latch timeout"));
                    } else {
                        future.complete(AgentResult.success(null, "waited"));
                    }
                } catch (InterruptedException e) {
                    future.complete(AgentResult.failure(null, "interrupted"));
                }
            });
            return future;
        });

        // Agent 2 counts down the latch immediately
        var agent2 = AgentRef.external("signaller", (Object ctx) -> {
            latch.countDown();
            return java.util.concurrent.CompletableFuture.completedFuture(AgentResult.success(null, "signalled"));
        });

        var strategy = new ChannelExecutionStrategy.Barrier<String>(
                AgentInvoker.defaultInvoker(), resultToDispatchBuilder());
        var binding = new ChannelBinding(UUID.randomUUID(), ChannelSemantic.BARRIER);
        var model   = buildModel(agent1, agent2);

        var result = strategy.run(binding, model, "go", dispatcher)
                             .await().atMost(java.time.Duration.ofSeconds(5));

        assertThat(result).isInstanceOf(ExecutionResult.Completed.class);
        @SuppressWarnings("unchecked")
        var results = (List<AgentResult>) ((ExecutionResult.Completed) result).result();
        assertThat(results).allMatch(r -> r.status() == AgentResult.AgentResultStatus.SUCCESS);
        assertThat(dispatched).hasSize(2);
    }


    private static Function<AgentResult, MessageDispatch.Builder> resultToDispatchBuilder() {
        return result -> MessageDispatch.builder()
                .content(result.output() != null ? result.output().toString() : "")
                .type(MessageType.STATUS)
                .actorType(ActorType.AGENT);
    }

    private static ExecutionModel<String> buildModel(AgentRef... agents) {
        var candidates = java.util.Arrays.stream(agents)
                .map(a -> new RoutingCandidate(a, null)).toList();
        return new ExecutionModel<>(
                new FirstMatchRouting<>(c -> true), new IdentityDecomposition<>(),
                new OnExplicitDispatch<>(), new PassThrough<>(),
                new MaxIterationsTermination<>(1), () -> candidates,
                FailurePolicy.defaults(), List.of(), "test");
    }
}
