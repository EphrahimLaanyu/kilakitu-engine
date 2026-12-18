package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.security.AttemptLimiter;
import com.nawiri.rentpesa.engine.serviceimpl.CartServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Housekeeping that has to happen but has nowhere else to live.
 *
 * Two tables grow on their own and nothing reads the old rows. The attempt
 * table gains a row for every address an attacker types at the sign-in box,
 * and abandoned guest carts accumulate one per browser that ever added an item
 * and never came back.
 *
 * Behind the job lock, because the deletes are harmless run twice but three
 * engines each doing them hourly is three times the work for one row's benefit.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MaintenanceJobs {

    private final AttemptLimiter attemptLimiter;
    private final CartServiceImpl cartService;
    private final JobLock jobLock;

    /** On the hour, on whichever instance gets there first. */
    @Scheduled(cron = "0 7 * * * *")
    public void purgeStaleAttempts() {
        jobLock.runExclusively("kilakitu.purge-login-attempts", () -> {
            try {
                int removed = attemptLimiter.purgeIdle();
                if (removed > 0) {
                    log.info("Purged {} idle sign-in attempt records", removed);
                }
            } catch (RuntimeException exception) {
                log.error("Could not purge idle sign-in attempt records", exception);
            }
        });
    }

    /** Nightly, well away from shopping hours. */
    @Scheduled(cron = "0 40 3 * * *", zone = "Africa/Nairobi")
    public void purgeAbandonedCarts() {
        jobLock.runExclusively("kilakitu.purge-abandoned-carts", () -> {
            try {
                int removed = cartService.purgeAbandonedCarts();
                if (removed > 0) {
                    log.info("Purged {} guest carts abandoned for over {} days",
                            removed, CartServiceImpl.GUEST_CART_TTL.toDays());
                }
            } catch (RuntimeException exception) {
                log.error("Could not purge abandoned guest carts", exception);
            }
        });
    }
}
