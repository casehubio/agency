package io.casehub.agency.orchestration.model;

import org.jspecify.annotations.Nullable;

public sealed interface AggregationModel {
    record PassThrough() implements AggregationModel {}
    record CollectAll() implements AggregationModel {}
    record MajorityVote() implements AggregationModel {}
    record Auction(@Nullable String auctionType) implements AggregationModel {}
}
