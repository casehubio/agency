package io.casehub.agency.interception;

import io.casehub.qhorus.api.spi.DispatchAdvisory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

public class InterceptorChain {

    private static final Logger LOG = Logger.getLogger(InterceptorChain.class.getName());
    private final List<AgentInterceptor> interceptors;

    private InterceptorChain(List<AgentInterceptor> interceptors) {
        this.interceptors = interceptors;
    }

    public static InterceptorChain of(List<AgentInterceptor> interceptors) {
        var sorted = interceptors.stream()
            .sorted(Comparator.comparingInt(AgentInterceptor::priority)
                .thenComparing(i -> i.getClass().getName()))
            .toList();
        return new InterceptorChain(sorted);
    }

    public ChainResult evaluate(InterceptContext ctx) {
        var advisories = new ArrayList<DispatchAdvisory>();

        for (var interceptor : interceptors) {
            InterceptResult result;
            try {
                result = interceptor.intercept(ctx);
            } catch (Exception e) {
                if (interceptor.failOpen()) {
                    LOG.log(Level.WARNING, "Interceptor " + interceptor.getClass().getName()
                        + " threw exception, treating as PassThrough", e);
                    continue;
                }
                LOG.log(Level.SEVERE, "Fail-closed interceptor " + interceptor.getClass().getName()
                    + " threw exception, rejecting", e);
                return new ChainResult(
                    new InterceptResult.Reject("Interceptor failed: " + e.getMessage(), Map.of()),
                    List.copyOf(advisories));
            }

            switch (result) {
                case InterceptResult.Execute exec -> {
                    return new ChainResult(exec, List.copyOf(advisories));
                }
                case InterceptResult.Gate gate -> {
                    return new ChainResult(gate, List.copyOf(advisories));
                }
                case InterceptResult.Reject reject -> {
                    return new ChainResult(reject, List.copyOf(advisories));
                }
                case InterceptResult.Advise advise -> {
                    advisories.add(advise.advisory());
                }
                case InterceptResult.PassThrough ignored -> {}
            }
        }

        return new ChainResult(null, List.copyOf(advisories));
    }
}
