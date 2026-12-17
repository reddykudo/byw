package in.byw.contributor.application;

import java.util.UUID;
import java.util.function.Supplier;

public interface ContributorTransactions {
    <T> T executeLogin(Supplier<T> work);
    <T> T executeAsContributor(UUID contributorId, Supplier<T> work);
    <T> T executeAsOperator(String operatorId, String protectedReason, Supplier<T> work);
    void afterCommit(Runnable action);
    void afterRollback(Runnable action);
}
