package io.casehub.agency.orchestration.aggregation;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import io.casehub.worker.api.Worker;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MajorityVoteTest {

    @Test
    void selectsMostCommonOutput() {
        var r1 = AgentResult.success(AgentRef.worker(mock(Worker.class)), "yes");
        var r2 = AgentResult.success(AgentRef.worker(mock(Worker.class)), "no");
        var r3 = AgentResult.success(AgentRef.worker(mock(Worker.class)), "yes");
        var agg = new MajorityVote<String>();

        var aggregated = agg.aggregate(List.of(r1, r2, r3), new AggregationContext<>("state"));

        assertThat(aggregated).isInstanceOf(AggregationResult.Resolved.class);
        assertThat(((AggregationResult.Resolved) aggregated).value()).isEqualTo("yes");
    }

    @Test
    void deadlocksOnTie() {
        var r1 = AgentResult.success(AgentRef.worker(mock(Worker.class)), "yes");
        var r2 = AgentResult.success(AgentRef.worker(mock(Worker.class)), "no");
        var agg = new MajorityVote<String>();

        var aggregated = agg.aggregate(List.of(r1, r2), new AggregationContext<>("state"));

        assertThat(aggregated).isInstanceOf(AggregationResult.Deadlocked.class);
    }

    private static AgentResult successResult(String output) {
        var agent = AgentRef.external((Object i) ->
                                              CompletableFuture.completedFuture(AgentResult.success(null, output)));
        return new AgentResult(agent, output, Duration.ZERO, AgentResult.AgentResultStatus.SUCCESS);
    }

    private static AgentResult failureResult(String error) {
        var agent = AgentRef.external((Object i) ->
                                              CompletableFuture.completedFuture(AgentResult.success(null, error)));
        return new AgentResult(agent, error, Duration.ZERO, AgentResult.AgentResultStatus.FAILURE);
    }

    @Test
    void excludesFailureResultsFromVoting() {
        var vote = new MajorityVote<String>();
        var results = List.of(
                successResult("A"),
                failureResult("error"),
                failureResult("error"),
                successResult("A"),
                successResult("B"));
        var result = vote.aggregate(results, new AggregationContext<>("ctx"));

        assertThat(result).isInstanceOf(AggregationResult.Resolved.class);
        assertThat(((AggregationResult.Resolved) result).value()).isEqualTo("A");
    }

    @Test
    void requiresMajorityNotPlurality() {
        var vote    = new MajorityVote<String>();
        var results = List.of(successResult("A"), successResult("B"), successResult("C"));
        var result  = vote.aggregate(results, new AggregationContext<>("ctx"));

        assertThat(result).isInstanceOf(AggregationResult.Deadlocked.class);
    }

    @Test
    void allFailuresProducesDeadlocked() {
        var vote    = new MajorityVote<String>();
        var results = List.of(failureResult("err1"), failureResult("err2"));
        var result  = vote.aggregate(results, new AggregationContext<>("ctx"));

        assertThat(result).isInstanceOf(AggregationResult.Deadlocked.class);
    }
}
