package io.casehub.agency.orchestration.multiswarm;

import io.casehub.platform.agent.budget.AgentBudgetView;
import io.casehub.platform.agent.budget.AutonomyBudgetPool;
import io.casehub.platform.agent.budget.BudgetGrant;
import io.casehub.platform.agent.budget.BudgetPriority;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class BudgetGatedConflictMediator implements ConflictMediator {
    private static final System.Logger LOG = System.getLogger(BudgetGatedConflictMediator.class.getName());


    private final ConflictMediator primary;
    private final ConflictMediator fallback;
    private volatile @Nullable AgentBudgetView budgetView;

    public BudgetGatedConflictMediator(ConflictMediator primary, ConflictMediator fallback) {
        this.primary = Objects.requireNonNull(primary);
        this.fallback = Objects.requireNonNull(fallback);
    }

    public void bindPool(AutonomyBudgetPool pool) {
        this.budgetView = pool.createView("l3-mediator", BudgetPriority.RESERVED);
    }

    ConflictMediator primary()  { return primary; }
    ConflictMediator fallback() { return fallback; }

    @Override
    public MediationResult mediate(ConflictContext context) {
        var view = this.budgetView;
        if (view == null) {
            return fallback.mediate(context);
        }
        var grant = view.tryAcquire();
        if (grant instanceof BudgetGrant.Denied) {
            return fallback.mediate(context);
        }
        try {
            return primary.mediate(context);
        } catch (Exception e) {
            LOG.log(System.Logger.Level.WARNING, "Primary mediator failed, falling back to heuristic", e);
            return fallback.mediate(context);
        }
    }
}
