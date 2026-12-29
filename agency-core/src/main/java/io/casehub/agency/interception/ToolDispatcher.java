package io.casehub.agency.interception;

@FunctionalInterface
public interface ToolDispatcher {
    void dispatch(ToolCall call);
}
