package com.nawiri.rentpesa.engine.config;

import org.springframework.boot.autoconfigure.transaction.PlatformTransactionManagerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;

/**
 * Makes "no transaction here" really mean no database connection held.
 *
 * MpesaServiceImpl#express and #expressCallback are marked NOT_SUPPORTED so
 * they do not hold a database connection while they wait on Safaricom. Out of
 * the box that did not work: Spring still opened a Hibernate session for the
 * whole NOT_SUPPORTED method (synchronisation is on by default even without a
 * transaction), and with Spring's connection mode a session keeps the first
 * connection it borrows until it closes. Measured on Postgres with a slow
 * Safaricom stand-in: ten prompts waiting on the token call held all ten pool
 * connections for the full 25 seconds, and every checkout behind them failed
 * with "Connection is not available" - the flash-sale outage this was meant to
 * prevent.
 *
 * Synchronising only on actual transactions means a NOT_SUPPORTED method gets
 * no session of its own: each repository call inside it runs in its own short
 * transaction and returns its connection straight away. Methods that do run in
 * a transaction behave exactly as before.
 */
@Configuration
public class TransactionConfig {

    @Bean
    public PlatformTransactionManagerCustomizer<AbstractPlatformTransactionManager> onlyRealTransactionsHoldConnections() {
        return manager -> manager.setTransactionSynchronization(
                AbstractPlatformTransactionManager.SYNCHRONIZATION_ON_ACTUAL_TRANSACTION);
    }
}
