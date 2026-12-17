package in.byw.contributor.infrastructure;

import in.byw.contributor.application.ContributorTransactions;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.MDC;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("sandbox")
public class SpringContributorTransactions implements ContributorTransactions {
    private static final Logger logger = LoggerFactory.getLogger(SpringContributorTransactions.class);
    private final TransactionTemplate transactions;

    private final AuditContextRepository audit;

    SpringContributorTransactions(PlatformTransactionManager manager, AuditContextRepository audit) {
        this.audit = audit;
        transactions = new TransactionTemplate(manager);
    }

    @Override
    public <T> T executeLogin(Supplier<T> work) {
        // Login counters are system writes. No contributor identity has been authenticated yet.
        return execute("SYSTEM", "Contributor", work);
    }

    @Override
    public <T> T executeAsContributor(UUID contributorId, Supplier<T> work) {
        return execute("CONTRIBUTOR", contributorId.toString(), work);
    }

    @Override
    public <T> T executeAsOperator(String operatorId, String protectedReason, Supplier<T> work) {
        return execute("OPERATOR", operatorId, () -> {
            audit.setPaymentAccountReason(protectedReason);
            return work.get();
        });
    }

    private <T> T execute(String actorType, String actorId, Supplier<T> work) {
        logger.atDebug().addKeyValue("layer", "transaction").addKeyValue("operation", "execute")
                .addKeyValue("step", "requested").log("transaction_requested");
        return transactions.execute(status -> {
            logger.atDebug().addKeyValue("layer", "transaction").addKeyValue("operation", "execute")
                    .addKeyValue("step", "entered").addKeyValue("newTransaction", status.isNewTransaction()).log("transaction_entered");
            if (status.isNewTransaction() && TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new CompletionLogger());
            }
            audit.setLocalActor(actorType, actorId, MDC.get("requestId"));
            logger.atDebug().addKeyValue("layer", "transaction").addKeyValue("operation", "execute")
                    .addKeyValue("step", "audit_context_set").addKeyValue("actorType", actorType)
                    .log("contributor_step");
            logger.atDebug().addKeyValue("layer", "transaction").addKeyValue("operation", "execute")
                    .addKeyValue("step", "executing_work").log("contributor_step");
            return work.get();
        });
    }

    private static final class CompletionLogger implements TransactionSynchronization {
        @Override
        public void afterCompletion(int completion) {
            String outcome = switch (completion) {
                case STATUS_COMMITTED -> "committed";
                case STATUS_ROLLED_BACK -> "rolled_back";
                default -> "unknown";
            };
            logger.atInfo().addKeyValue("layer", "transaction").addKeyValue("operation", "execute")
                    .addKeyValue("step", "finished").addKeyValue("outcome", outcome).log("transaction_completed");
        }
    }

    @Override
    public void afterCommit(Runnable action) {
        logger.atDebug().addKeyValue("layer", "transaction").addKeyValue("operation", "afterCommit")
                .addKeyValue("step", "checking_commit_synchronization").log("contributor_step");
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                action.run();
            }
        });
    }

    @Override
    public void afterRollback(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                logger.atDebug().addKeyValue("layer", "transaction").addKeyValue("operation", "afterRollback")
                        .addKeyValue("step", "checking_rollback").log("contributor_step");
                if (status == STATUS_ROLLED_BACK) action.run();
            }
        });
    }
}
