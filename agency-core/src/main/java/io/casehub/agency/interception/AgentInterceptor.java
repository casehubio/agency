package io.casehub.agency.interception;

public interface AgentInterceptor {
    InterceptResult intercept(InterceptContext ctx);
    int priority();

    default boolean failOpen() {return true;}

}
