package com.nawiri.rentpesa.engine.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * A pool of its own for M-Pesa STK pushes.
 *
 * Pushes used to run on the JVM-wide ForkJoin common pool, shared with every
 * SMS and anything else that called CompletableFuture.runAsync. On the 2-vCPU
 * server that pool has one worker, so during a burst of checkouts the pushes
 * queued behind each other (and behind SMS) for minutes: customers got their
 * prompt after the order had already expired and its stock had gone back on
 * sale. A push spends almost all its time waiting on Safaricom, not on the
 * CPU, so it gets enough threads to have many in flight at once - but a
 * bounded number, so a flood of checkouts cannot open unlimited connections.
 *
 * When even the queue is full the push is dropped with an error in the log
 * rather than run on the request thread: the order stays unpaid and expires
 * normally (PaymentReconciler), and the customer can retry or pay by paybill.
 */
@Slf4j
@Configuration
public class AsyncConfig {

    @Bean(name = "mpesaPushExecutor")
    public Executor mpesaPushExecutor(
            @Value("${app.payments.push-threads:16}") int threads,
            @Value("${app.payments.push-queue:1000}") int queue) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(threads);
        executor.setMaxPoolSize(threads);
        executor.setQueueCapacity(queue);
        executor.setThreadNamePrefix("mpesa-push-");
        // Let in-flight pushes finish on a graceful shutdown (server.shutdown=graceful).
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.setRejectedExecutionHandler((task, pool) ->
                log.error("M-Pesa push queue is full ({} waiting); a push was dropped. The order stays unpaid "
                        + "and will expire normally.", pool.getQueue().size()));
        executor.initialize();
        return executor;
    }
}
