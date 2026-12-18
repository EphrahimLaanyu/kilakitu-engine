package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.shop.ShopDtos;
import com.nawiri.rentpesa.engine.entity.Deal;
import com.nawiri.rentpesa.engine.entity.OrderDetail;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.DealRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.service.CheckoutPricing;
import com.nawiri.rentpesa.engine.service.PricedLine;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Timed deals: staff schedule them, checkout charges them, and an order that
 * gives its stock back gives its deal units back too.
 *
 * Money rules, all on the server:
 *  - a deal is live only between its start and end, by the engine's clock;
 *  - the deal price is always below the product's everyday price (and the
 *    lower of the two is charged if the product is repriced mid-deal);
 *  - with a cap, no more than maxunits are ever sold at the deal price, even
 *    with a thousand buyers in the same second (DealRepository#claim).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DealService {

    /** Longest a single deal may run. A "flash" sale longer than a month is a price change. */
    static final Duration MAX_LENGTH = Duration.ofDays(31);

    /** Furthest ahead a deal may be scheduled. */
    static final Duration MAX_LEAD = Duration.ofDays(180);

    private final DealRepository dealRepository;
    private final ProductRepository productRepository;
    private final DealBook dealBook;

    // ---- checkout ---------------------------------------------------------------

    /** The deal live now for each of these products, by product id. Read from the database. */
    @Transactional(readOnly = true)
    public Map<Integer, Deal> liveDeals(Collection<Integer> productIds, Timestamp now) {
        Map<Integer, Deal> live = new HashMap<>();
        if (productIds.isEmpty()) {
            return live;
        }
        for (Deal d : dealRepository.findLive(productIds, now)) {
            live.putIfAbsent(d.getProductfk(), d);
        }
        return live;
    }

    /**
     * Prices each line: the deal price while a deal is live, else the everyday
     * price. A capped deal that cannot cover the quantity is refused with how
     * many are left, rather than quietly charging some units at full price.
     */
    public List<PricedLine> price(List<Map.Entry<Product, Integer>> lines, Timestamp now) {
        List<Integer> ids = lines.stream().map(l -> l.getKey().getId()).toList();
        Map<Integer, Deal> live = liveDeals(ids, now);
        List<PricedLine> priced = new ArrayList<>();
        for (Map.Entry<Product, Integer> line : lines) {
            Product product = line.getKey();
            int quantity = line.getValue();
            int regular = CheckoutPricing.unitPrice(product.getCost(), product.getDiscount());
            Deal deal = live.get(product.getId());
            if (deal == null) {
                priced.add(new PricedLine(product, quantity, regular, regular, null));
                continue;
            }
            if (deal.getMaxunits() != null) {
                int left = deal.getMaxunits() - deal.getSoldunits();
                if (left <= 0) {
                    throw new BadRequestException("The deal on " + product.getName()
                            + " has sold out. Remove it from your cart to buy it at the usual price.");
                }
                if (left < quantity) {
                    throw new BadRequestException("Only " + left + " of " + product.getName()
                            + " are left at the deal price. Lower the quantity to " + left + ".");
                }
            }
            priced.add(new PricedLine(product, quantity, regular, Math.min(deal.getDealprice(), regular), deal.getId()));
        }
        return priced;
    }

    /**
     * Takes deal units for an order, after its stock has been reserved and in
     * product-id order (products, then deals, then promo: the one lock order
     * every path uses). Any refusal throws and rolls the whole order back.
     */
    public void claim(List<PricedLine> lines, Timestamp now) {
        List<PricedLine> ordered = new ArrayList<>(lines);
        ordered.sort(Comparator.comparingInt(l -> l.product().getId()));
        for (PricedLine line : ordered) {
            if (!line.onDeal()) {
                continue;
            }
            if (dealRepository.claim(line.dealId(), line.quantity(), now) == 0) {
                throw new BadRequestException("The deal on " + line.product().getName()
                        + " has just ended or sold out. Please check your cart and try again.");
            }
        }
    }

    /** An order released its stock: its deal units go back on sale. */
    public void giveBack(List<OrderDetail> details) {
        for (OrderDetail d : inProductOrder(details)) {
            if (d.getDealfk() != null) {
                dealRepository.giveBack(d.getDealfk(), Math.max(d.getQuantity(), 1));
            }
        }
    }

    /** A paid order is being reinstated: it takes its deal units again. */
    public void retake(List<OrderDetail> details) {
        for (OrderDetail d : inProductOrder(details)) {
            if (d.getDealfk() != null) {
                dealRepository.retake(d.getDealfk(), Math.max(d.getQuantity(), 1));
            }
        }
    }

    /** What can still be bought at the deal price, given the product's stock. */
    public static int leftAtDealPrice(Deal deal, int stock) {
        int left = Math.max(stock, 0);
        if (deal.getMaxunits() != null) {
            left = Math.min(left, Math.max(deal.getMaxunits() - deal.getSoldunits(), 0));
        }
        return left;
    }

    // ---- staff ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ShopDtos.DealRow> list(String state) {
        long now = System.currentTimeMillis();
        String wanted = state == null || state.isBlank() ? "ALL" : state.trim().toUpperCase(Locale.ROOT);
        List<ShopDtos.DealRow> rows = new ArrayList<>();
        for (Deal d : dealRepository.findAllByOrderByStartsatDesc()) {
            ShopDtos.DealRow row = row(d, now);
            if ("ALL".equals(wanted) || wanted.equals(row.state())) {
                rows.add(row);
            }
        }
        return rows;
    }

    @Transactional
    public ShopDtos.DealRow create(ShopDtos.DealRequest request, User actor) {
        if (request == null || request.productId() == null) {
            throw new BadRequestException("Choose the product for this deal");
        }
        Product product = liveProduct(request.productId());
        long now = System.currentTimeMillis();
        Instant start = request.startsAt() == null ? Instant.ofEpochMilli(now) : request.startsAt();
        Instant end = request.endsAt();
        int regular = CheckoutPricing.unitPrice(product.getCost(), product.getDiscount());
        int price = checkedPrice(request.dealPrice(), regular);
        checkWindow(start, end, now, true);
        Integer cap = checkedCap(request.maxUnits(), 0);
        refuseOverlap(product.getId(), start, end, 0);

        Deal saved = dealRepository.save(Deal.builder()
                .productfk(product.getId())
                .title(title(request.title()))
                .dealprice(price)
                .startsat(Timestamp.from(start))
                .endsat(Timestamp.from(end))
                .maxunits(cap)
                .status(Deal.ACTIVE)
                .createdby(actorName(actor))
                .createdat(new Timestamp(now))
                .build());
        log.info("Deal {} created by {}: {} at KES {} (usually {}) from {} to {}{}", saved.getId(), actorName(actor),
                product.getName(), price, regular, start, end, cap == null ? "" : ", at most " + cap + " units");
        refreshAfterCommit();
        return row(dealRepository.findById(saved.getId()).orElse(saved), now);
    }

    /**
     * Changes a deal that has not ended. Its start can move only while it has
     * not started; a cap can never go below what has already been sold.
     */
    @Transactional
    public ShopDtos.DealRow update(int id, ShopDtos.DealRequest request, User actor) {
        Deal deal = dealRepository.findById(id).orElseThrow(() -> new EntityNotFoundException("No such deal"));
        long now = System.currentTimeMillis();
        if (deal.getStatus() != Deal.ACTIVE || deal.getEndsat().getTime() <= now) {
            throw new BadRequestException("This deal has ended or was cancelled and can no longer be changed. "
                    + "Create a new one instead.");
        }
        if (request.productId() != null && request.productId() != deal.getProductfk()) {
            throw new BadRequestException("A deal's product cannot be changed. End it and create a new one.");
        }
        Product product = liveProduct(deal.getProductfk());
        int regular = CheckoutPricing.unitPrice(product.getCost(), product.getDiscount());
        boolean started = deal.getStartsat().getTime() <= now;

        Instant start = deal.getStartsat().toInstant();
        if (request.startsAt() != null && !request.startsAt().equals(start)) {
            if (started) {
                throw new BadRequestException("This deal has already started, so its start time cannot change");
            }
            start = request.startsAt();
        }
        Instant end = request.endsAt() == null ? deal.getEndsat().toInstant() : request.endsAt();
        checkWindow(start, end, now, !started);
        refuseOverlap(deal.getProductfk(), start, end, deal.getId());

        if (request.dealPrice() != null) {
            deal.setDealprice(checkedPrice(request.dealPrice(), regular));
        }
        int sold = dealRepository.soldUnits(deal.getId());
        if (request.maxUnits() != null) {
            deal.setMaxunits(request.maxUnits() <= 0 ? null : checkedCap(request.maxUnits(), sold));
        }
        if (request.title() != null) {
            deal.setTitle(title(request.title()));
        }
        deal.setStartsat(Timestamp.from(start));
        deal.setEndsat(Timestamp.from(end));
        Deal saved = dealRepository.save(deal);
        log.info("Deal {} changed by {}: KES {}, {} to {}, cap {}", id, actorName(actor), saved.getDealprice(),
                start, end, saved.getMaxunits());
        refreshAfterCommit();
        return row(saved, now);
    }

    /** Ends a live deal now, or cancels one that has not started. */
    @Transactional
    public ShopDtos.DealRow end(int id, User actor) {
        Deal deal = dealRepository.findById(id).orElseThrow(() -> new EntityNotFoundException("No such deal"));
        long now = System.currentTimeMillis();
        if (deal.getStatus() != Deal.ACTIVE || deal.getEndsat().getTime() <= now) {
            throw new BadRequestException("This deal has already ended");
        }
        if (deal.getStartsat().getTime() > now) {
            deal.setStatus(Deal.CANCELLED);
            log.info("Deal {} cancelled before it started by {}", id, actorName(actor));
        } else {
            deal.setEndsat(new Timestamp(Math.max(now, deal.getStartsat().getTime() + 1)));
            log.info("Deal {} ended early by {}", id, actorName(actor));
        }
        Deal saved = dealRepository.save(deal);
        refreshAfterCommit();
        return row(saved, now);
    }

    // ---- helpers ----------------------------------------------------------------

    ShopDtos.DealRow row(Deal d, long now) {
        Product product = productRepository.findById(d.getProductfk());
        int regular = product == null ? 0 : CheckoutPricing.unitPrice(product.getCost(), product.getDiscount());
        int stock = product == null ? 0 : Math.max(product.getQuantity(), 0);
        Integer soldNow = dealRepository.soldUnits(d.getId());
        int sold = soldNow == null ? d.getSoldunits() : soldNow;
        d.setSoldunits(sold);
        int price = Math.min(d.getDealprice(), regular == 0 ? d.getDealprice() : regular);
        String state = state(d, now);
        List<String> warnings = new ArrayList<>();
        if ("LIVE".equals(state) || "UPCOMING".equals(state)) {
            if (product == null || product.getStatus() != 1) {
                warnings.add("The product is not on sale (not approved or deleted), so nobody can buy this deal.");
            } else if (stock == 0) {
                warnings.add("Out of stock: shoppers see the deal as sold out.");
            }
            if (d.getDealprice() >= regular && regular > 0) {
                warnings.add("The product's price is now at or below the deal price, so the deal saves nothing.");
            }
            if (d.getMaxunits() != null && d.getMaxunits() > stock && stock > 0) {
                warnings.add("The cap (" + d.getMaxunits() + ") is more than the stock (" + stock + ").");
            }
        }
        return new ShopDtos.DealRow(d.getId(), d.getProductfk(), product == null ? "(deleted product)" : product.getName(),
                d.getTitle(), regular, price, DealBook.percentOff(price, regular), d.getStartsat().toInstant(),
                d.getEndsat().toInstant(), d.getMaxunits(), sold, leftAtDealPrice(d, stock), stock, state,
                d.getCreatedby(), d.getCreatedat() == null ? null : d.getCreatedat().toInstant(), warnings);
    }

    static String state(Deal d, long now) {
        if (d.getStatus() != Deal.ACTIVE) {
            return "CANCELLED";
        }
        if (d.getEndsat().getTime() <= now) {
            return "ENDED";
        }
        return d.getStartsat().getTime() <= now ? "LIVE" : "UPCOMING";
    }

    private Product liveProduct(int productId) {
        Product product = productRepository.findById(productId);
        if (product == null) {
            throw new EntityNotFoundException("No such product");
        }
        if (product.getStatus() != 1) {
            throw new BadRequestException(product.getName() + " is not approved for sale, so it cannot go on a deal");
        }
        return product;
    }

    private static int checkedPrice(Integer price, int regular) {
        if (price == null || price < 1) {
            throw new BadRequestException("Enter the deal price in shillings");
        }
        if (price >= regular) {
            throw new BadRequestException("The deal price must be below the product's price (KES " + regular + ")");
        }
        return price;
    }

    private static void checkWindow(Instant start, Instant end, long now, boolean startMayMove) {
        if (end == null) {
            throw new BadRequestException("Choose when the deal ends");
        }
        if (!end.isAfter(start)) {
            throw new BadRequestException("The deal must end after it starts");
        }
        if (end.toEpochMilli() <= now) {
            throw new BadRequestException("The end time has already passed");
        }
        if (Duration.between(start, end).compareTo(MAX_LENGTH) > 0) {
            throw new BadRequestException("A deal can run for at most " + MAX_LENGTH.toDays() + " days");
        }
        if (startMayMove && start.isAfter(Instant.ofEpochMilli(now).plus(MAX_LEAD))) {
            throw new BadRequestException("A deal can be scheduled at most " + MAX_LEAD.toDays() + " days ahead");
        }
    }

    private static Integer checkedCap(Integer cap, int sold) {
        if (cap == null || cap <= 0) {
            return null;
        }
        if (cap > 100_000) {
            throw new BadRequestException("A cap of " + cap + " units looks like a typing mistake");
        }
        if (cap < sold) {
            throw new BadRequestException(sold + " have already been sold at this price, so the cap cannot be lower");
        }
        return cap;
    }

    private void refuseOverlap(int productId, Instant start, Instant end, int exceptId) {
        if (dealRepository.countOverlapping(productId, Timestamp.from(start), Timestamp.from(end), exceptId) > 0) {
            throw new BadRequestException("This product already has a deal during that time. "
                    + "End or change that one first.");
        }
    }

    private static String title(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        String t = title.trim();
        if (t.length() > 120) {
            throw new BadRequestException("Keep the deal title under 120 characters");
        }
        return t;
    }

    private static String actorName(User actor) {
        return actor == null ? "system" : actor.getEmail();
    }

    private static List<OrderDetail> inProductOrder(List<OrderDetail> details) {
        List<OrderDetail> ordered = new ArrayList<>(details);
        ordered.sort(Comparator.comparingInt(OrderDetail::getProductfk));
        return ordered;
    }

    /** Staff see their change on the storefront straight away, not at the next 5-second refresh. */
    private void refreshAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dealBook.scheduledRefresh();
                }
            });
        } else {
            dealBook.scheduledRefresh();
        }
    }
}
