package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.FulfilmentStatus;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.OrderDetail;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.repository.OrderDetailRepository;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.ReviewRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.service.JobLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;

/**
 * Asks customers to review what they received, a few days after it arrived.
 *
 * A few days rather than on delivery, because someone who has not yet opened
 * the box has nothing useful to say — and because a delivery SMS already goes
 * out at that moment, and two messages in a row is how you teach people to
 * ignore you.
 *
 * Every guard here exists to protect two things: the customer's patience and
 * the SMS bill. It is off until switched on, it never looks further back than
 * a fixed window, it stops at a daily cap, and it stamps each order so no
 * restart can ask twice.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReviewRequestService {

    private static final long DAY_MS = Duration.ofDays(1).toMillis();

    private final OrderRepository orderRepository;
    private final OrderDetailRepository orderDetailRepository;
    private final ReviewRepository reviewRepository;
    private final UserRepository userRepository;
    private final SmsServiceImpl smsService;
    private final JobLock jobLock;

    /** Off by default. Switching it on is a deliberate act with a cost per message. */
    @Value("${app.review-request.enabled:false}")
    private boolean enabled;

    /** How long after delivery to ask. Long enough to have used the thing. */
    @Value("${app.review-request.delay-days:3}")
    private int delayDays;

    /**
     * How far back to look. Without this, the first run after switching the
     * feature on would text every customer in the history of the shop.
     */
    @Value("${app.review-request.max-age-days:14}")
    private int maxAgeDays;

    /** Most messages one run may send, so a backlog cannot empty the SMS balance. */
    @Value("${app.review-request.daily-cap:50}")
    private int dailyCap;

    @Value("${app.review-request.site-url:https://www.kilakitu.co.ke}")
    private String siteUrl;


    /** Runs once a day at 10am, a civil hour to receive a text. */
    // Pinned to Nairobi: servers usually run in UTC, which would send these at 1pm.
    @Scheduled(cron = "${app.review-request.cron:0 0 10 * * *}", zone = "Africa/Nairobi")
    public void askForReviews() {
        if (!enabled) {
            return;
        }

        // A scheduled job is scheduled on EVERY instance. With two engines this
        // fires twice at 10am, and both read the same candidate list before
        // either has stamped any of them - so the same customer is texted twice
        // about the same delivery, and the SMS bill doubles. PaymentReconciler
        // already guards itself this way; this job did not.
        boolean ran = jobLock.runExclusively("kilakitu.review-requests", this::sendReviewRequests);
        if (!ran) {
            log.info("Another instance is sending review requests; nothing to do here");
        }
    }

    /** The work itself, run by whichever instance holds the lock. */
    private void sendReviewRequests() {
        long now = System.currentTimeMillis();
        Timestamp notAfter = new Timestamp(now - (long) delayDays * DAY_MS);
        Timestamp notBefore = new Timestamp(now - (long) maxAgeDays * DAY_MS);

        if (notBefore.after(notAfter)) {
            log.warn("Review requests are misconfigured: max-age-days must be larger than delay-days");
            return;
        }

        List<Order> candidates = orderRepository
                .findAllByFulfilmentstatusAndReviewrequestedatIsNullAndFulfilmentupdatedatBetweenOrderByFulfilmentupdatedatAsc(
                        FulfilmentStatus.DELIVERED.name(), notBefore, notAfter);

        int sent = 0;
        int skipped = 0;
        for (Order order : candidates) {
            if (sent >= dailyCap) {
                log.info("Review requests stopped at the daily cap of {}; {} orders still waiting",
                        dailyCap, candidates.size() - sent - skipped);
                break;
            }
            if (askAbout(order)) {
                sent += 1;
            } else {
                skipped += 1;
            }
        }

        if (sent > 0 || skipped > 0) {
            log.info("Review requests: {} sent, {} skipped, {} considered", sent, skipped, candidates.size());
        }
    }

    /** True when a message actually went out. */
    private boolean askAbout(Order order) {
        try {
            User customer = userRepository.findById(order.getUserfk()).orElse(null);
            if (customer == null || customer.getPhone() == null || customer.getPhone().isBlank()) {
                stamp(order);
                return false;
            }

            List<OrderDetail> lines = orderDetailRepository.findAllByOrderfk(order.getId());
            if (lines.isEmpty()) {
                stamp(order);
                return false;
            }

            // Nothing to ask if they have already said something about all of it.
            boolean allReviewed = lines.stream()
                    .allMatch(line -> reviewRepository.existsByProductfkAndUserfk(line.getProductfk(), customer.getId()));
            if (allReviewed) {
                stamp(order);
                return false;
            }

            int productId = lines.stream()
                    .map(OrderDetail::getProductfk)
                    .filter(id -> !reviewRepository.existsByProductfkAndUserfk(id, customer.getId()))
                    .findFirst()
                    .orElse(lines.get(0).getProductfk());

            String message = "Hi " + firstName(customer) + ", how was your KilaKitu order "
                    + order.getOrderid() + "? A quick review helps other shoppers: "
                    + siteUrl + "/productdetail/" + productId;

            String phone = customer.getPhone();
            smsService.sendSms(phone, message);

            // Stamped only after the send was attempted, so a crash mid-run
            // leaves the order to be picked up tomorrow rather than skipped.
            stamp(order);
            return true;
        } catch (Exception exception) {
            log.error("Could not ask for a review on order {}", order.getOrderid(), exception);
            return false;
        }
    }

    private void stamp(Order order) {
        order.setReviewrequestedat(new Timestamp(System.currentTimeMillis()));
        orderRepository.save(order);
    }

    private String firstName(User customer) {
        String name = customer.getName() == null ? "" : customer.getName().trim();
        if (name.isEmpty()) {
            return "there";
        }
        return name.split("\\s+")[0];
    }
}
