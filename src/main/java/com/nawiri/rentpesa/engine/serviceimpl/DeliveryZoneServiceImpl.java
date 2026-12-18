package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.DeliveryZoneRequest;
import com.nawiri.rentpesa.engine.entity.DeliveryZone;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.DeliveryZoneRepository;
import com.nawiri.rentpesa.engine.service.DeliveryZoneService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class DeliveryZoneServiceImpl implements DeliveryZoneService {

    private final DeliveryZoneRepository deliveryZoneRepository;

    /**
     * Seeds a starting set of zones the first time the service runs, so the
     * storefront always has something to offer. Existing rows are never
     * touched: once these are edited in the admin they are the source of truth.
     */
    @PostConstruct
    void seedDefaultZones() {
        if (deliveryZoneRepository.count() > 0) {
            return;
        }

        List<DeliveryZone> defaults = List.of(
                zone("nairobi-cbd", "Nairobi CBD pickup point", 0,
                        "Ready for collection within 24 hours", 0, 1),
                zone("nairobi", "Nairobi and surrounds", 300,
                        "Same day if ordered before 2pm, otherwise next day", 10000, 2),
                zone("major-town", "Mombasa, Kisumu, Nakuru, Eldoret", 450,
                        "1 to 2 business days", 15000, 3),
                zone("countrywide", "Anywhere else in Kenya", 650,
                        "2 to 4 business days", 20000, 4)
        );

        deliveryZoneRepository.saveAll(defaults);
        log.warn("Seeded {} PLACEHOLDER delivery zones. The fees are examples, not "
                 + "this shop's prices, and customers are charged them at checkout. "
                 + "Set the real amounts in the admin under Delivery Zones.", defaults.size());
    }

    @Override
    public List<DeliveryZone> findAllActive() {
        return deliveryZoneRepository.findAllByStatusOrderByPriorityAscFeeAsc(1);
    }

    @Override
    public DeliveryZone resolve(String code) {
        if (code != null && !code.isBlank()) {
            DeliveryZone zone = deliveryZoneRepository.findByCodeIgnoreCase(code.trim());
            if (zone != null && zone.getStatus() == 1) {
                return zone;
            }
            log.warn("Unknown or retired delivery zone '{}', falling back to the default", code);
        }

        List<DeliveryZone> active = findAllActive();
        return active.isEmpty() ? null : active.get(0);
    }

    @Override
    public int feeFor(DeliveryZone zone, int itemsTotal) {
        if (zone == null) {
            return 0;
        }

        boolean qualifiesForFreeDelivery = zone.getFreedeliveryabove() > 0
                && itemsTotal >= zone.getFreedeliveryabove();

        return qualifiesForFreeDelivery ? 0 : Math.max(zone.getFee(), 0);
    }

    @Override
    public List<DeliveryZone> findAllForAdmin() {
        return deliveryZoneRepository.findAllByOrderByPriorityAscFeeAsc();
    }

    @Override
    @Transactional
    public DeliveryZone create(DeliveryZoneRequest request) {
        String code = normalisedCode(request.getCode());
        if (deliveryZoneRepository.findByCodeIgnoreCase(code) != null) {
            throw new BadRequestException("A delivery zone with the code '" + code + "' already exists");
        }
        DeliveryZone zone = DeliveryZone.builder()
                .code(code)
                .name(requiredText(request.getName(), "Name"))
                .fee(checkedFee(request.getFee()))
                .estimate(text(request.getEstimate()))
                .freedeliveryabove(checkedThreshold(request.getFreedeliveryabove()))
                .status(request.getStatus() == null ? 1 : normalisedStatus(request.getStatus()))
                .priority(request.getPriority() == null ? nextPriority() : request.getPriority())
                .payondelivery(request.getPayondelivery() == null || request.getPayondelivery())
                .build();
        DeliveryZone saved = deliveryZoneRepository.save(zone);
        log.info("Delivery zone '{}' created at KES {}", saved.getCode(), saved.getFee());
        return saved;
    }

    @Override
    @Transactional
    public DeliveryZone update(int id, DeliveryZoneRequest request) {
        DeliveryZone zone = deliveryZoneRepository.findById(id)
                .orElseThrow(() -> new BadRequestException("No delivery zone with id " + id));

        // The code is how customers, existing orders and the mobile app refer to
        // this zone. Renaming it would orphan all three, so it is fixed at birth.
        if (request.getCode() != null
                && !normalisedCode(request.getCode()).equals(zone.getCode())) {
            throw new BadRequestException(
                    "A zone's code cannot be changed once customers and past orders refer to it. "
                    + "Retire this zone and create a new one instead.");
        }

        int oldFee = zone.getFee();
        if (request.getName() != null)              zone.setName(requiredText(request.getName(), "Name"));
        if (request.getFee() != null)               zone.setFee(checkedFee(request.getFee()));
        if (request.getEstimate() != null)          zone.setEstimate(text(request.getEstimate()));
        if (request.getFreedeliveryabove() != null) zone.setFreedeliveryabove(checkedThreshold(request.getFreedeliveryabove()));
        if (request.getStatus() != null)            zone.setStatus(normalisedStatus(request.getStatus()));
        if (request.getPriority() != null)          zone.setPriority(request.getPriority());
        if (request.getPayondelivery() != null) {
            if (zone.isPayondelivery() != request.getPayondelivery()) {
                log.warn("Pay on delivery for '{}' switched {}", zone.getCode(), request.getPayondelivery() ? "ON" : "OFF");
            }
            zone.setPayondelivery(request.getPayondelivery());
        }

        DeliveryZone saved = deliveryZoneRepository.save(zone);
        if (oldFee != saved.getFee()) {
            // Money changing is worth a line of its own: this is what customers
            // start being charged from the next checkout onwards.
            log.warn("Delivery fee for '{}' changed from KES {} to KES {}",
                     saved.getCode(), oldFee, saved.getFee());
        }
        return saved;
    }

    @Override
    @Transactional
    public DeliveryZone retire(int id) {
        DeliveryZone zone = deliveryZoneRepository.findById(id)
                .orElseThrow(() -> new BadRequestException("No delivery zone with id " + id));

        // Refuse to remove the last way of getting an order delivered. Without
        // one, resolve() returns null, every fee becomes zero, and the shop
        // quietly gives away delivery until somebody notices.
        if (zone.getStatus() == 1 && findAllActive().size() <= 1) {
            throw new BadRequestException(
                    "This is the only delivery zone customers can choose. "
                    + "Add another before retiring this one.");
        }
        zone.setStatus(0);
        log.info("Delivery zone '{}' retired", zone.getCode());
        return deliveryZoneRepository.save(zone);
    }

    // ---- validation ------------------------------------------------------
    // Fees are money and go straight onto a customer's bill, so every value is
    // checked here rather than trusted from the browser.

    private String normalisedCode(String code) {
        String trimmed = requiredText(code, "Code").toLowerCase();
        if (!trimmed.matches("[a-z0-9-]{2,50}")) {
            throw new BadRequestException(
                    "A zone code may use lower-case letters, numbers and hyphens only, "
                    + "2 to 50 characters, for example 'nairobi-cbd'");
        }
        return trimmed;
    }

    private String requiredText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new BadRequestException(field + " is required");
        }
        return value.trim();
    }

    private String text(String value) {
        return value == null ? null : value.trim();
    }

    private int checkedFee(Integer fee) {
        if (fee == null) {
            throw new BadRequestException("Fee is required. Use 0 for free delivery.");
        }
        if (fee < 0) {
            throw new BadRequestException("A delivery fee cannot be negative");
        }
        // A mistyped fee is worse than a missing one: it is charged silently.
        if (fee > 100000) {
            throw new BadRequestException("A delivery fee of KES " + fee
                    + " looks like a typing mistake. The most allowed is KES 100,000.");
        }
        return fee;
    }

    private int checkedThreshold(Integer above) {
        if (above == null) {
            return 0;
        }
        if (above < 0) {
            throw new BadRequestException("A free-delivery threshold cannot be negative");
        }
        return above;
    }

    private int normalisedStatus(int status) {
        if (status != 0 && status != 1) {
            throw new BadRequestException("Status must be 1 (selectable) or 0 (retired)");
        }
        return status;
    }

    private int nextPriority() {
        return deliveryZoneRepository.findAllByOrderByPriorityAscFeeAsc().stream()
                .mapToInt(DeliveryZone::getPriority).max().orElse(0) + 1;
    }

    private DeliveryZone zone(String code, String name, int fee, String estimate, int freeAbove, int priority) {
        return DeliveryZone.builder()
                .code(code)
                .name(name)
                .fee(fee)
                .estimate(estimate)
                .freedeliveryabove(freeAbove)
                .status(1)
                .priority(priority)
                .build();
    }
}
