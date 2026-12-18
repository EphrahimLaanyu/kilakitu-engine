package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.shop.ShopDtos;
import com.nawiri.rentpesa.engine.entity.Deal;
import com.nawiri.rentpesa.engine.repository.DealRepository;
import com.nawiri.rentpesa.engine.service.CheckoutPricing;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The live and upcoming deals, held in memory and refreshed every few seconds.
 *
 * WHY IN MEMORY. During a flash sale every visitor's deals page, every product
 * card and every countdown asks "is this on a deal, and how many are left?".
 * Answering each from Postgres would put the sale's whole page traffic on the
 * database at the moment it is busiest taking orders. This answers from one
 * small snapshot instead, rebuilt with two queries every
 * {@code app.deals.refresh-ms} (5 s) and straight after staff change a deal.
 *
 * WHAT IT IS NOT. It never decides money. Checkout prices from the database
 * (DealService#liveDeals) and takes deal units with an atomic update
 * (DealRepository#claim), so the worst a stale snapshot can do is show a "left"
 * count a few seconds old. Whether a deal is live is worked out from its start
 * and end times at the moment of asking, not at the last refresh, so a deal
 * starts and ends on the second everywhere.
 *
 * Product JSON reads it through {@link #viewFor(int)} (see Product#getDeal), so
 * a product served from the 60-second catalogue cache still shows the deal as
 * it is now.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DealBook {

    /** How far ahead upcoming deals are shown. */
    private static final long UPCOMING_WINDOW_MS = 7L * 24 * 3600 * 1000;

    private static volatile DealBook instance;

    private final DealRepository dealRepository;

    /** One deal's state at the last refresh, with what its product looked like then. */
    record Entry(Deal deal, String name, String coverimage, String category, String brand,
                 int regularPrice, int stock, boolean productLive) {}

    private volatile List<Entry> entries = List.of();
    private volatile Map<Integer, List<Entry>> byProduct = Map.of();

    @PostConstruct
    void register() {
        instance = this;
    }

    /** The deal a product shows now (live, else the next one coming), or null. Safe before start-up. */
    public static ShopDtos.DealView viewFor(int productId) {
        DealBook book = instance;
        return book == null ? null : book.view(productId, System.currentTimeMillis());
    }

    @Scheduled(initialDelayString = "${app.deals.refresh-initial-ms:3000}", fixedDelayString = "${app.deals.refresh-ms:5000}")
    public void scheduledRefresh() {
        try {
            refresh();
        } catch (RuntimeException e) {
            // Keep serving the last snapshot; the next tick tries again.
            log.warn("Could not refresh the deal snapshot: {}", e.getMessage());
        }
    }

    /** Rebuilds the snapshot now. Called after staff create, change or end a deal. */
    public synchronized void refresh() {
        long now = System.currentTimeMillis();
        List<Deal> deals = dealRepository.findWindow(new Timestamp(now), new Timestamp(now + UPCOMING_WINDOW_MS));
        Set<Integer> productIds = new LinkedHashSet<>();
        deals.forEach(d -> productIds.add(d.getProductfk()));
        Map<Integer, Object[]> facts = new HashMap<>();
        if (!productIds.isEmpty()) {
            for (Object[] row : dealRepository.productFacts(productIds)) {
                facts.put((Integer) row[0], row);
            }
        }
        List<Entry> fresh = new ArrayList<>();
        Map<Integer, List<Entry>> index = new HashMap<>();
        for (Deal d : deals) {
            Object[] p = facts.get(d.getProductfk());
            if (p == null) {
                continue;
            }
            int regular = CheckoutPricing.unitPrice(num(p[2]), num(p[3]));
            Entry e = new Entry(d, (String) p[1], (String) p[6], (String) p[7], (String) p[8],
                    regular, Math.max(num(p[4]), 0), num(p[5]) == 1);
            fresh.add(e);
            index.computeIfAbsent(d.getProductfk(), k -> new ArrayList<>()).add(e);
        }
        entries = List.copyOf(fresh);
        byProduct = Map.copyOf(index);
    }

    /** The storefront's deals page, worked out against the clock now. */
    public ShopDtos.DealsPage page() {
        long now = System.currentTimeMillis();
        List<ShopDtos.DealCard> live = new ArrayList<>();
        List<ShopDtos.DealCard> upcoming = new ArrayList<>();
        for (Entry e : entries) {
            if (!e.productLive()) {
                continue;
            }
            Deal d = e.deal();
            if (d.getEndsat().getTime() <= now) {
                continue;
            }
            ShopDtos.DealCard card = card(e);
            if (d.getStartsat().getTime() <= now) {
                live.add(card);
            } else {
                upcoming.add(card);
            }
        }
        // Soonest to end first: that is where the urgency is.
        live.sort(java.util.Comparator.comparing(ShopDtos.DealCard::endsAt));
        return new ShopDtos.DealsPage(Instant.ofEpochMilli(now), live, upcoming);
    }

    /** The price a product sells at now by the snapshot (for browsing and sorting only). */
    public int displayPrice(int productId, int regularPrice) {
        ShopDtos.DealView view = view(productId, System.currentTimeMillis());
        return view != null && view.live() ? Math.min(view.price(), regularPrice) : regularPrice;
    }

    /** Product ids with a deal live right now. */
    public Set<Integer> liveProductIds() {
        long now = System.currentTimeMillis();
        Set<Integer> ids = new LinkedHashSet<>();
        for (Entry e : entries) {
            if (e.deal().isLiveAt(now)) {
                ids.add(e.deal().getProductfk());
            }
        }
        return ids;
    }

    private ShopDtos.DealView view(int productId, long now) {
        List<Entry> list = byProduct.get(productId);
        if (list == null) {
            return null;
        }
        Entry chosen = null;
        for (Entry e : list) {
            Deal d = e.deal();
            if (d.getEndsat().getTime() <= now) {
                continue;
            }
            if (d.getStartsat().getTime() <= now) {
                chosen = e;
                break;
            }
            if (chosen == null || d.getStartsat().before(chosen.deal().getStartsat())) {
                chosen = e;
            }
        }
        if (chosen == null) {
            return null;
        }
        Deal d = chosen.deal();
        boolean live = d.getStartsat().getTime() <= now;
        int price = Math.min(d.getDealprice(), chosen.regularPrice());
        return new ShopDtos.DealView(d.getId(), d.getTitle(), price, chosen.regularPrice(),
                percentOff(price, chosen.regularPrice()), d.getStartsat().toInstant(), d.getEndsat().toInstant(),
                live, left(chosen), d.getMaxunits());
    }

    private ShopDtos.DealCard card(Entry e) {
        Deal d = e.deal();
        int price = Math.min(d.getDealprice(), e.regularPrice());
        int left = left(e);
        return new ShopDtos.DealCard(d.getId(), d.getProductfk(), e.name(), e.coverimage(), e.category(), e.brand(),
                d.getTitle(), e.regularPrice(), price, percentOff(price, e.regularPrice()),
                d.getStartsat().toInstant(), d.getEndsat().toInstant(), d.getMaxunits(), d.getSoldunits(), left,
                e.stock(), left <= 0);
    }

    /** What can still be bought at the deal price: the stock, or the cap's remainder if smaller. */
    static int left(Entry e) {
        return DealService.leftAtDealPrice(e.deal(), e.stock());
    }

    static int percentOff(int price, int regular) {
        if (regular <= 0 || price >= regular) {
            return 0;
        }
        return (int) Math.floor((regular - price) * 100.0 / regular);
    }

    private static int num(Object o) {
        return o == null ? 0 : ((Number) o).intValue();
    }
}
