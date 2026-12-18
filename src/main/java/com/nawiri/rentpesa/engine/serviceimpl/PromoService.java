package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.shop.ShopDtos;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.PromoCode;
import com.nawiri.rentpesa.engine.entity.PromoRedemption;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.exception.PromoCodeNotRecognisedException;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.PromoCodeRepository;
import com.nawiri.rentpesa.engine.repository.PromoRedemptionRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.service.PricedLine;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.AbstractMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Promo codes: checked, priced and counted on the server only.
 *
 * Rules:
 *  - live between its start and end, while switched on, while uses remain;
 *  - the discount is worked out on the qualifying items only (items already on
 *    a deal are left out unless the code says otherwise), never on delivery;
 *  - a percent code can be capped in shillings; nothing ever makes a checkout
 *    free or negative (at least KES 1 of goods is always charged);
 *  - each customer account may use a code perphonelimit times (a guest is one
 *    account per phone number, so this is per phone for guests too);
 *  - the last use goes to exactly one checkout (PromoCodeRepository#claimUse),
 *    and an order that is cancelled, expires or fails gives its use back.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PromoService {

    /** Wrong codes one address may try per window before it must wait. */
    static final int MAX_MISSES = 30;
    static final Duration MISS_WINDOW = Duration.ofMinutes(10);

    private final PromoCodeRepository promoRepository;
    private final PromoRedemptionRepository redemptionRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final SettingsService settingsService;
    private final DealService dealService;

    private final Map<String, Deque<Long>> misses = new ConcurrentHashMap<>();

    /** What a valid code takes off this cart. */
    public record Quote(PromoCode promo, int discount, int itemsTotal) {
        public int itemsAfterDiscount() {
            return itemsTotal - discount;
        }
    }

    // ---- checkout ---------------------------------------------------------------

    /**
     * The discount this code gives on these lines, or a BadRequestException
     * saying plainly why it does not apply. A blank code is "no code": null.
     */
    @Transactional(readOnly = true)
    public Quote quote(String rawCode, List<PricedLine> lines, Integer userId, Timestamp now) {
        if (rawCode == null || rawCode.isBlank()) {
            return null;
        }
        if (!settingsService.flag("promo.enabled")) {
            throw new BadRequestException("Promo codes are switched off right now");
        }
        String code = normalise(rawCode);
        PromoCode promo = promoRepository.findByCode(code);
        if (promo == null) {
            throw new PromoCodeNotRecognisedException("We don't recognise the code " + code);
        }
        if (promo.getStatus() != 1) {
            throw new BadRequestException("The code " + code + " is no longer active");
        }
        if (promo.getStartsat().after(now)) {
            throw new BadRequestException("The code " + code + " is not active yet");
        }
        if (!promo.getEndsat().after(now)) {
            throw new BadRequestException("The code " + code + " has expired");
        }
        Integer usedNow = promoRepository.uses(promo.getId());
        int used = usedNow == null ? promo.getUses() : usedNow;
        if (promo.getMaxuses() != null && used >= promo.getMaxuses()) {
            throw new BadRequestException("The code " + code + " has been fully used");
        }
        if (userId != null && redemptionRepository.countLiveForUser(promo.getId(), userId) >= promo.getPerphonelimit()) {
            throw new BadRequestException(promo.getPerphonelimit() == 1
                    ? "You have already used the code " + code
                    : "You have used the code " + code + " the most times allowed");
        }

        int itemsTotal = 0;
        int eligible = 0;
        for (PricedLine line : lines) {
            itemsTotal = Math.addExact(itemsTotal, line.lineTotal());
            if (!line.onDeal() || promo.isIncludedeals()) {
                eligible = Math.addExact(eligible, line.lineTotal());
            }
        }
        if (eligible <= 0) {
            throw new BadRequestException("The code " + code + " does not apply to items that are already on a deal");
        }
        if (eligible < promo.getMinspend()) {
            throw new BadRequestException("Spend at least KES " + promo.getMinspend() + " on qualifying items to use "
                    + code + " (you have KES " + eligible + ")");
        }
        long discount = PromoCode.PERCENT.equals(promo.getKind())
                ? (long) eligible * promo.getAmount() / 100
                : promo.getAmount();
        if (promo.getMaxdiscount() != null) {
            discount = Math.min(discount, promo.getMaxdiscount());
        }
        discount = Math.min(discount, eligible);
        // Never a free order: M-Pesa cannot take KES 0, and a free order is a
        // pricing mistake nobody intended.
        discount = Math.min(discount, itemsTotal - 1L);
        if (discount < 1) {
            throw new BadRequestException("The code " + code + " gives no discount on this cart");
        }
        return new Quote(promo, (int) discount, itemsTotal);
    }

    /**
     * Takes one use of the code for this order. Runs inside the order's
     * transaction after stock and deal units are taken; a refusal rolls the
     * order back. The use is claimed before the per-customer count is read, so
     * one customer's two simultaneous checkouts cannot both slip under it.
     */
    public void redeem(Quote quote, Order order, int userId, Timestamp now) {
        if (quote == null) {
            return;
        }
        PromoCode promo = quote.promo();
        if (promoRepository.claimUse(promo.getId(), now) == 0) {
            throw new BadRequestException("The code " + promo.getCode() + " has just run out or ended. "
                    + "Remove it to place your order.");
        }
        if (redemptionRepository.countLiveForUser(promo.getId(), userId) >= promo.getPerphonelimit()) {
            throw new BadRequestException("You have already used the code " + promo.getCode());
        }
        redemptionRepository.save(PromoRedemption.builder()
                .promofk(promo.getId())
                .orderfk(order.getId())
                .userfk(userId)
                .discount(quote.discount())
                .released(false)
                .createdat(now)
                .build());
        log.info("Order {} used promo {} for KES {}", order.getOrderid(), promo.getCode(), quote.discount());
    }

    /** The order gave its stock back (cancelled, expired, failed): it gives its use back too. */
    public void release(int orderId) {
        PromoRedemption r = redemptionRepository.findByOrderfk(orderId);
        if (r == null || r.isReleased()) {
            return;
        }
        r.setReleased(true);
        redemptionRepository.save(r);
        promoRepository.giveBackUse(r.getPromofk());
    }

    /** A paid order is being reinstated: it takes its use again. */
    public void reinstate(int orderId) {
        PromoRedemption r = redemptionRepository.findByOrderfk(orderId);
        if (r == null || !r.isReleased()) {
            return;
        }
        r.setReleased(false);
        redemptionRepository.save(r);
        promoRepository.retakeUse(r.getPromofk());
    }

    // ---- the storefront's "Apply" button ---------------------------------------

    /**
     * Prices a cart with a code, without placing anything, so the shopper sees
     * the discount before paying. Checkout repeats every check for real.
     */
    @Transactional(readOnly = true)
    public ShopDtos.PromoQuoteResponse check(ShopDtos.PromoQuoteRequest request, Integer signedInUserId, String address) {
        if (request == null || request.code() == null || request.code().isBlank()) {
            return new ShopDtos.PromoQuoteResponse(false, null, 0, 0, 0, "Enter a promo code", null);
        }
        if (tooManyMisses(address)) {
            return new ShopDtos.PromoQuoteResponse(false, null, 0, 0, 0,
                    "Too many codes tried. Please wait a few minutes and try again.", null);
        }
        List<Map.Entry<Product, Integer>> lines = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (ShopDtos.PromoItem item : request.items() == null ? List.<ShopDtos.PromoItem>of() : request.items()) {
            if (item == null || item.productId() == null || item.quantity() == null || item.quantity() < 1
                    || !seen.add(item.productId())) {
                continue;
            }
            Product product = productRepository.findById(item.productId().intValue());
            if (product != null && product.getStatus() == 1) {
                lines.add(new AbstractMap.SimpleEntry<>(product, Math.min(item.quantity(), 1000)));
            }
        }
        if (lines.isEmpty()) {
            return new ShopDtos.PromoQuoteResponse(false, null, 0, 0, 0, "Your cart is empty", null);
        }
        Timestamp now = new Timestamp(System.currentTimeMillis());
        Integer userId = signedInUserId != null ? signedInUserId : guestId(request.phone());
        List<PricedLine> priced;
        try {
            priced = dealService.price(lines, now);
        } catch (BadRequestException e) {
            return new ShopDtos.PromoQuoteResponse(false, null, 0, 0, 0, e.getMessage(), null);
        }
        int itemsTotal = priced.stream().mapToInt(PricedLine::lineTotal).sum();
        try {
            Quote q = quote(request.code(), priced, userId, now);
            return new ShopDtos.PromoQuoteResponse(true, q.promo().getCode(), q.discount(), q.itemsTotal(),
                    q.itemsAfterDiscount(), "You save KES " + q.discount(), q.promo().getDescription());
        } catch (BadRequestException e) {
            if (e instanceof PromoCodeNotRecognisedException) {
                recordMiss(address);
            }
            return new ShopDtos.PromoQuoteResponse(false, null, 0, itemsTotal, itemsTotal, e.getMessage(), null);
        }
    }

    // ---- staff ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ShopDtos.PromoRow> list() {
        long now = System.currentTimeMillis();
        return promoRepository.findAllByOrderByIdDesc().stream().map(p -> row(p, now)).toList();
    }

    @Transactional
    public ShopDtos.PromoRow create(ShopDtos.PromoRequest request, User actor) {
        if (request == null) {
            throw new BadRequestException("Fill in the promo code");
        }
        String code = normalise(request.code());
        if (promoRepository.findByCode(code) != null) {
            throw new BadRequestException("The code " + code + " already exists");
        }
        long now = System.currentTimeMillis();
        PromoCode promo = PromoCode.builder()
                .code(code)
                .status(1)
                .createdby(actor == null ? "system" : actor.getEmail())
                .createdat(new Timestamp(now))
                .perphonelimit(1)
                .build();
        apply(promo, request, now, true);
        PromoCode saved = promoRepository.save(promo);
        log.info("Promo {} created by {}: {} {} from {} to {}", code, saved.getCreatedby(), saved.getKind(),
                saved.getAmount(), saved.getStartsat(), saved.getEndsat());
        return row(saved, now);
    }

    @Transactional
    public ShopDtos.PromoRow update(int id, ShopDtos.PromoRequest request, User actor) {
        PromoCode promo = promoRepository.findById(id).orElseThrow(() -> new EntityNotFoundException("No such promo code"));
        if (request.code() != null && !normalise(request.code()).equals(promo.getCode())) {
            throw new BadRequestException("A code cannot be renamed once customers may have it. Create a new one.");
        }
        long now = System.currentTimeMillis();
        apply(promo, request, now, false);
        Integer usedNow = promoRepository.uses(promo.getId());
        if (promo.getMaxuses() != null && usedNow != null && promo.getMaxuses() < usedNow) {
            throw new BadRequestException(usedNow + " uses have already been taken, so the limit cannot be lower");
        }
        PromoCode saved = promoRepository.save(promo);
        log.info("Promo {} changed by {}", promo.getCode(), actor == null ? "system" : actor.getEmail());
        return row(saved, now);
    }

    @Transactional
    public ShopDtos.PromoRow setEnabled(int id, boolean enabled, User actor) {
        PromoCode promo = promoRepository.findById(id).orElseThrow(() -> new EntityNotFoundException("No such promo code"));
        promo.setStatus(enabled ? 1 : 0);
        log.info("Promo {} {} by {}", promo.getCode(), enabled ? "enabled" : "disabled",
                actor == null ? "system" : actor.getEmail());
        return row(promoRepository.save(promo), System.currentTimeMillis());
    }

    @Transactional(readOnly = true)
    public List<ShopDtos.RedemptionRow> redemptions(int id) {
        List<ShopDtos.RedemptionRow> rows = new ArrayList<>();
        for (PromoRedemption r : redemptionRepository.findAllByPromofkOrderByIdDesc(id)) {
            Order order = orderRepository.findById(r.getOrderfk());
            User user = userRepository.findById(r.getUserfk()).orElse(null);
            rows.add(new ShopDtos.RedemptionRow(r.getOrderfk(), order == null ? null : order.getOrderid(),
                    user == null ? "?" : maskedPhone(user.getPhone()), r.getDiscount(), r.isReleased(),
                    r.getCreatedat() == null ? null : r.getCreatedat().toInstant()));
        }
        return rows;
    }

    // ---- helpers ----------------------------------------------------------------

    private void apply(PromoCode promo, ShopDtos.PromoRequest r, long now, boolean creating) {
        if (r.kind() != null || creating) {
            String kind = r.kind() == null ? "" : r.kind().trim().toUpperCase(Locale.ROOT);
            if (!PromoCode.PERCENT.equals(kind) && !PromoCode.FIXED.equals(kind)) {
                throw new BadRequestException("Choose PERCENT (a share off) or FIXED (shillings off)");
            }
            promo.setKind(kind);
        }
        if (r.amount() != null || creating) {
            int amount = r.amount() == null ? 0 : r.amount();
            if (PromoCode.PERCENT.equals(promo.getKind()) && (amount < 1 || amount > 90)) {
                throw new BadRequestException("A percentage code takes 1 to 90 percent off");
            }
            if (PromoCode.FIXED.equals(promo.getKind()) && (amount < 1 || amount > 1_000_000)) {
                throw new BadRequestException("Enter how many shillings the code takes off");
            }
            promo.setAmount(amount);
        } else if (PromoCode.PERCENT.equals(promo.getKind()) && promo.getAmount() > 90) {
            throw new BadRequestException("A percentage code takes 1 to 90 percent off");
        }
        if (r.description() != null) {
            String d = r.description().trim();
            if (d.length() > 200) {
                throw new BadRequestException("Keep the description under 200 characters");
            }
            promo.setDescription(d.isEmpty() ? null : d);
        }
        if (r.minSpend() != null || creating) {
            int min = r.minSpend() == null ? 0 : r.minSpend();
            if (min < 0) {
                throw new BadRequestException("The minimum spend cannot be negative");
            }
            promo.setMinspend(min);
        }
        if (r.maxDiscount() != null) {
            promo.setMaxdiscount(r.maxDiscount() <= 0 ? null : r.maxDiscount());
        }
        if (r.maxUses() != null) {
            promo.setMaxuses(r.maxUses() <= 0 ? null : r.maxUses());
        }
        if (r.perPhoneLimit() != null) {
            if (r.perPhoneLimit() < 1 || r.perPhoneLimit() > 100) {
                throw new BadRequestException("Uses per customer must be 1 to 100");
            }
            promo.setPerphonelimit(r.perPhoneLimit());
        }
        if (r.includeDeals() != null) {
            promo.setIncludedeals(r.includeDeals());
        }
        Instant start = r.startsAt() != null ? r.startsAt()
                : promo.getStartsat() != null ? promo.getStartsat().toInstant() : Instant.ofEpochMilli(now);
        Instant end = r.endsAt() != null ? r.endsAt() : promo.getEndsat() == null ? null : promo.getEndsat().toInstant();
        if (end == null) {
            throw new BadRequestException("Choose when the code expires");
        }
        if (!end.isAfter(start)) {
            throw new BadRequestException("The code must expire after it starts");
        }
        if (Duration.between(start, end).toDays() > 366) {
            throw new BadRequestException("A code can run for at most a year");
        }
        promo.setStartsat(Timestamp.from(start));
        promo.setEndsat(Timestamp.from(end));
    }

    private ShopDtos.PromoRow row(PromoCode p, long now) {
        Integer usedNow = promoRepository.uses(p.getId());
        int used = usedNow == null ? p.getUses() : usedNow;
        String state;
        if (p.getStatus() != 1) {
            state = "DISABLED";
        } else if (p.getEndsat().getTime() <= now) {
            state = "EXPIRED";
        } else if (p.getStartsat().getTime() > now) {
            state = "SCHEDULED";
        } else if (p.getMaxuses() != null && used >= p.getMaxuses()) {
            state = "USED_UP";
        } else {
            state = "ACTIVE";
        }
        return new ShopDtos.PromoRow(p.getId(), p.getCode(), p.getDescription(), p.getKind(), p.getAmount(),
                p.getMinspend(), p.getMaxdiscount(), p.getStartsat().toInstant(), p.getEndsat().toInstant(),
                p.getMaxuses(), used, p.getPerphonelimit(), p.isIncludedeals(), p.getStatus() == 1, state,
                redemptionRepository.totalDiscount(p.getId()), p.getCreatedby(),
                p.getCreatedat() == null ? null : p.getCreatedat().toInstant());
    }

    static String normalise(String raw) {
        String code = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9_-]{3,40}")) {
            throw new BadRequestException("A promo code is 3 to 40 letters, numbers, - or _");
        }
        return code;
    }

    /** A guest's account is found by phone number, so a guest's limit is per phone. */
    private Integer guestId(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.matches("0[17]\\d{8}")) {
            digits = "254" + digits.substring(1);
        } else if (digits.matches("[17]\\d{8}")) {
            digits = "254" + digits;
        }
        User user = userRepository.findByPhone(digits);
        return user == null ? null : user.getId();
    }

    private boolean tooManyMisses(String address) {
        if (address == null) {
            return false;
        }
        Deque<Long> times = misses.get(address);
        if (times == null) {
            return false;
        }
        long since = System.currentTimeMillis() - MISS_WINDOW.toMillis();
        synchronized (times) {
            while (!times.isEmpty() && times.peekFirst() < since) {
                times.pollFirst();
            }
            return times.size() >= MAX_MISSES;
        }
    }

    private void recordMiss(String address) {
        if (address == null) {
            return;
        }
        Deque<Long> times = misses.computeIfAbsent(address, k -> new ArrayDeque<>());
        synchronized (times) {
            times.addLast(System.currentTimeMillis());
        }
        if (misses.size() > 20_000) {
            long since = System.currentTimeMillis() - MISS_WINDOW.toMillis();
            misses.entrySet().removeIf(e -> e.getValue().isEmpty() || e.getValue().peekLast() < since);
        }
    }

    static String maskedPhone(String phone) {
        if (phone == null || phone.length() < 6) {
            return "?";
        }
        return phone.substring(0, 5) + "***" + phone.substring(phone.length() - 3);
    }
}
