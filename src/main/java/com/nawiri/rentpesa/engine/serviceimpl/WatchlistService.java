package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.shop.ShopDtos;
import com.nawiri.rentpesa.engine.entity.Deal;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.entity.Watch;
import com.nawiri.rentpesa.engine.entity.WatchAlert;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.repository.WatchAlertRepository;
import com.nawiri.rentpesa.engine.repository.WatchRepository;
import com.nawiri.rentpesa.engine.service.CheckoutPricing;
import com.nawiri.rentpesa.engine.service.JobLock;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The watchlist: a signed-in customer saves a product and gets one SMS when it
 * comes back in stock, or when its price drops below the lowest price they have
 * been told about (a deal counts).
 *
 * The check runs every few minutes on one engine only (JobLock). It compares
 * each watch with the product as it is now and sends at most one text per
 * watch per {@link #THROTTLE}, and at most watchlist.max_sms_per_run per run,
 * because every text is paid for. A text held back by either limit is not
 * lost: the watch is left as it was, so the next run sends it. Staff can turn
 * the texts off (watchlist.sms_enabled) without customers losing their lists.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WatchlistService {

    /** Most products one customer can watch. */
    static final int MAX_PER_CUSTOMER = 100;

    /** At most one watchlist text per watch in this window. */
    static final Duration THROTTLE = Duration.ofHours(12);

    public static final String RESTOCK = "RESTOCK";
    public static final String PRICE_DROP = "PRICE_DROP";

    private final WatchRepository watchRepository;
    private final WatchAlertRepository alertRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final DealService dealService;
    private final SettingsService settingsService;
    private final SmsServiceImpl smsService;
    private final JobLock jobLock;

    @Value("${app.public-url:https://kilakitu.co.ke}")
    private String publicUrl;

    private final AtomicReference<ShopDtos.AlertRun> lastRun = new AtomicReference<>();

    // ---- the customer -----------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ShopDtos.WatchRow> list(User user) {
        List<Watch> watches = watchRepository.findAllByUserfkOrderByIdDesc(user.getId());
        Map<Integer, Deal> deals = dealService.liveDeals(watches.stream().map(Watch::getProductfk).toList(), now());
        List<ShopDtos.WatchRow> rows = new ArrayList<>();
        for (Watch w : watches) {
            Product p = productRepository.findById(w.getProductfk());
            if (p == null) {
                continue;
            }
            int regular = CheckoutPricing.unitPrice(p.getCost(), p.getDiscount());
            Deal deal = deals.get(p.getId());
            int price = deal == null ? regular : Math.min(deal.getDealprice(), regular);
            rows.add(new ShopDtos.WatchRow(p.getId(), p.getName(), p.getCoverimage(), price, regular,
                    Math.max(p.getQuantity(), 0), inStock(p), w.isNotifyrestock(), w.isNotifyprice(),
                    w.getBaselineprice(), w.getCreatedat() == null ? null : w.getCreatedat().toInstant(), p.getDeal()));
        }
        return rows;
    }

    @Transactional(readOnly = true)
    public ShopDtos.WatchStatus status(User user, int productId) {
        Watch w = watchRepository.findByUserfkAndProductfk(user.getId(), productId);
        return w == null ? new ShopDtos.WatchStatus(false, false, false)
                : new ShopDtos.WatchStatus(true, w.isNotifyrestock(), w.isNotifyprice());
    }

    /** Starts watching, or changes what an existing watch alerts on. */
    @Transactional
    public ShopDtos.WatchStatus watch(User user, ShopDtos.WatchRequest request) {
        if (request == null || request.productId() == null) {
            throw new BadRequestException("Choose a product to watch");
        }
        Product p = productRepository.findById(request.productId().intValue());
        if (p == null || p.getStatus() != 1) {
            throw new EntityNotFoundException("That product is not available");
        }
        if (user.getPhone() == null || user.getPhone().isBlank()) {
            throw new BadRequestException("Add a phone number to your account to get watchlist alerts");
        }
        boolean restock = request.notifyRestock() == null || request.notifyRestock();
        boolean price = request.notifyPriceDrop() == null || request.notifyPriceDrop();
        Watch w = watchRepository.findByUserfkAndProductfk(user.getId(), p.getId());
        if (w == null) {
            if (watchRepository.countByUserfk(user.getId()) >= MAX_PER_CUSTOMER) {
                throw new BadRequestException("You can watch up to " + MAX_PER_CUSTOMER
                        + " products. Remove some to add more.");
            }
            w = Watch.builder()
                    .userfk(user.getId())
                    .productfk(p.getId())
                    .baselineprice(currentPrice(p, dealService.liveDeals(List.of(p.getId()), now()).get(p.getId())))
                    .wasinstock(inStock(p))
                    .createdat(now())
                    .build();
        }
        w.setNotifyrestock(restock);
        w.setNotifyprice(price);
        watchRepository.save(w);
        return new ShopDtos.WatchStatus(true, restock, price);
    }

    @Transactional
    public ShopDtos.WatchStatus unwatch(User user, int productId) {
        Watch w = watchRepository.findByUserfkAndProductfk(user.getId(), productId);
        if (w != null) {
            watchRepository.delete(w);
        }
        return new ShopDtos.WatchStatus(false, false, false);
    }

    // ---- the alert job ----------------------------------------------------------

    @Scheduled(initialDelayString = "${app.watchlist.initial-delay-ms:120000}",
               fixedDelayString = "${app.watchlist.check-ms:300000}")
    public void scheduledRun() {
        if (!settingsService.flag("watchlist.sms_enabled")) {
            return;
        }
        jobLock.runExclusively("watchlist-alerts", () -> {
            try {
                ShopDtos.AlertRun run = runAlerts();
                if (run.sent() > 0 || run.capped()) {
                    log.info("Watchlist: checked {}, sent {} ({} back in stock, {} price drops), {} held back{}",
                            run.checked(), run.sent(), run.restock(), run.priceDrop(), run.throttled(),
                            run.capped() ? "; hit the per-run limit" : "");
                }
            } catch (RuntimeException e) {
                log.error("Watchlist alert run failed", e);
            }
        });
    }

    /**
     * One pass over every watch. Public so staff can run it from the admin and
     * tests can run it directly. Sends nothing while watchlist.sms_enabled is off.
     */
    public ShopDtos.AlertRun runAlerts() {
        boolean enabled = settingsService.flag("watchlist.sms_enabled");
        int cap = settingsService.number("watchlist.max_sms_per_run");
        long nowMs = System.currentTimeMillis();
        Timestamp now = new Timestamp(nowMs);
        int checked = 0, sent = 0, restock = 0, drop = 0, throttled = 0;
        boolean capped = false;
        int after = 0;
        while (true) {
            List<Watch> batch = watchRepository.batchAfter(after, PageRequest.of(0, 500));
            if (batch.isEmpty()) {
                break;
            }
            after = batch.get(batch.size() - 1).getId();
            Set<Integer> productIds = new HashSet<>();
            Set<Integer> userIds = new HashSet<>();
            batch.forEach(w -> {
                productIds.add(w.getProductfk());
                userIds.add(w.getUserfk());
            });
            Map<Integer, Deal> deals = dealService.liveDeals(productIds, now);
            Map<Integer, Product> products = new HashMap<>();
            productIds.forEach(id -> {
                Product p = productRepository.findById(id.intValue());
                if (p != null) {
                    products.put(id, p);
                }
            });
            Map<Integer, User> users = new HashMap<>();
            userRepository.findAllById(userIds).forEach(u -> users.put(u.getId(), u));

            for (Watch w : batch) {
                checked++;
                Product p = products.get(w.getProductfk());
                if (p == null) {
                    continue;
                }
                boolean inStock = inStock(p);
                int price = currentPrice(p, deals.get(p.getId()));
                boolean backInStock = w.isNotifyrestock() && !w.isWasinstock() && inStock;
                boolean cheaper = w.isNotifyprice() && inStock && price < w.getBaselineprice();

                if (!backInStock && !cheaper) {
                    if (w.isWasinstock() != inStock) {
                        w.setWasinstock(inStock);
                        watchRepository.save(w);
                    }
                    continue;
                }
                User user = users.get(w.getUserfk());
                if (user == null || user.getPhone() == null || user.getPhone().isBlank()) {
                    continue;
                }
                if (w.getLastnotifiedat() != null && nowMs - w.getLastnotifiedat().getTime() < THROTTLE.toMillis()) {
                    throttled++;
                    continue;
                }
                if (!enabled || sent >= cap) {
                    capped = enabled;
                    continue;
                }
                String kind = cheaper ? PRICE_DROP : RESTOCK;
                // One watch's SMS/DB hiccup must not abort the whole run and
                // leave every watch after it unchecked until the next cycle.
                try {
                    smsService.sendSms(user.getPhone(), message(p, price, w.getBaselineprice(), cheaper, backInStock,
                            deals.get(p.getId())));
                    alertRepository.save(WatchAlert.builder().watchfk(w.getId()).userfk(w.getUserfk())
                            .productfk(p.getId()).kind(kind).price(price).sentat(now).build());
                    w.setLastnotifiedat(now);
                    w.setWasinstock(inStock);
                    if (cheaper) {
                        w.setBaselineprice(price);
                        drop++;
                    } else {
                        restock++;
                    }
                    watchRepository.save(w);
                    sent++;
                } catch (RuntimeException e) {
                    // Not persisted as notified, so the next run retries it -
                    // the same guarantee sendSms already gives on its own.
                    log.error("Watchlist alert failed for watch {} (user {}, product {})",
                            w.getId(), w.getUserfk(), p.getId(), e);
                }
            }
        }
        ShopDtos.AlertRun run = new ShopDtos.AlertRun(checked, sent, restock, drop, throttled, capped);
        lastRun.set(run);
        return run;
    }

    // ---- staff ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public ShopDtos.WatchlistStats stats() {
        Timestamp dayAgo = new Timestamp(System.currentTimeMillis() - Duration.ofDays(1).toMillis());
        List<ShopDtos.WatchedProduct> top = new ArrayList<>();
        for (Object[] row : watchRepository.mostWatched(PageRequest.of(0, 10))) {
            int productId = ((Number) row[0]).intValue();
            Product p = productRepository.findById(productId);
            if (p != null) {
                top.add(new ShopDtos.WatchedProduct(productId, p.getName(), ((Number) row[1]).longValue(),
                        Math.max(p.getQuantity(), 0), CheckoutPricing.unitPrice(p.getCost(), p.getDiscount())));
            }
        }
        long customers = watchRepository.countCustomers();
        return new ShopDtos.WatchlistStats(watchRepository.count(), customers, alertRepository.countBySentatAfter(dayAgo),
                alertRepository.countByKindAndSentatAfter(RESTOCK, dayAgo),
                alertRepository.countByKindAndSentatAfter(PRICE_DROP, dayAgo),
                settingsService.flag("watchlist.sms_enabled"), top);
    }

    public ShopDtos.AlertRun lastRun() {
        return lastRun.get();
    }

    // ---- helpers ----------------------------------------------------------------

    private String message(Product p, int price, int was, boolean cheaper, boolean backInStock, Deal deal) {
        String name = p.getName() == null ? "An item you saved" : p.getName();
        if (name.length() > 60) {
            name = name.substring(0, 57) + "...";
        }
        String link = publicUrl + "/productdetail/" + p.getId();
        if (cheaper) {
            return "KilaKitu: " + name + (backInStock ? " is back in stock and" : "") + " now KES " + price
                    + " (was KES " + was + ")" + (deal != null ? " - deal ends soon" : "") + ". " + link;
        }
        return "KilaKitu: " + name + " is back in stock at KES " + price + ". " + link;
    }

    private static boolean inStock(Product p) {
        return p.getStatus() == 1 && p.getQuantity() > 0;
    }

    private static int currentPrice(Product p, Deal deal) {
        int regular = CheckoutPricing.unitPrice(p.getCost(), p.getDiscount());
        return deal == null ? regular : Math.min(deal.getDealprice(), regular);
    }

    private static Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }
}
