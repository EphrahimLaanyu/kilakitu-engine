package com.nawiri.rentpesa.engine.serviceimpl;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Runs side effects (live WebSocket pushes, texts) only once the database change
 * they describe has actually been saved. Pushing from inside the transaction would
 * tell staff and customers about a change that could still be rolled back.
 */
final class AfterCommit {

    private AfterCommit() {
    }

    /** Runs the action once the current transaction commits (immediately if there is none). */
    static void run(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
