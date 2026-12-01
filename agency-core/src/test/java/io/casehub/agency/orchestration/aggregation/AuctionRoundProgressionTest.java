package io.casehub.agency.orchestration.aggregation;

import io.casehub.agency.core.AgentRef;
import io.casehub.agency.core.AgentResult;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class AuctionRoundProgressionTest {

    private static final Instant T1 = Instant.parse("2026-01-01T00:00:00Z");

    private final BidExtractor extractor = (result, round) -> {
        if (result.output() instanceof Double amount) {
            return new Bid(result.agent().name(), amount, round, T1);
        }
        return null;
    };

    private final AuctionAggregation aggregation = new AuctionAggregation(extractor);

    private AgentResult agentResult(String name, Object output) {
        return AgentResult.success(new AgentRef.ExternalAgent(name, null), output);
    }

    @Test
    void roundAdvancesWhenDriverFeedsBackPartialState() {
        var initialState = AuctionState.initial(AuctionType.ENGLISH, 50.0);

        var r1 = aggregation.aggregate(
                List.of(agentResult("a", 100.0), agentResult("b", 120.0)),
                new AggregationContext<>(initialState));
        assertThat(r1).isInstanceOf(AggregationResult.Partial.class);
        var partial1 = (AggregationResult.Partial) r1;
        var s1 = (AuctionState) partial1.collected();
        assertThat(s1.currentRound()).isEqualTo(1);

        var r2 = aggregation.aggregate(
                List.of(agentResult("a", 150.0), agentResult("b", 130.0)),
                new AggregationContext<>(initialState, Optional.of(partial1.nextState())));
        assertThat(r2).isInstanceOf(AggregationResult.Partial.class);
        var s2 = (AuctionState) ((AggregationResult.Partial) r2).collected();
        assertThat(s2.currentRound())
                .as("round should advance to 2 when driver feeds Partial.nextState() as previousState")
                .isEqualTo(2);
        assertThat(s2.currentHighBid().amount()).isEqualTo(150.0);
        assertThat(s2.bidHistory()).hasSize(4);
    }
}
