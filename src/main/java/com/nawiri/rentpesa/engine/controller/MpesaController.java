package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.mpesa.C2BCallback;
import com.nawiri.rentpesa.engine.dto.mpesa.ExpressCallback;
import com.nawiri.rentpesa.engine.service.IMpesaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/mps")
public class MpesaController {

    /** What Safaricom expects back so it stops retrying a delivered callback. */
    private static final Map<String, Object> ACKNOWLEDGEMENT =
            Map.of("ResultCode", 0, "ResultDesc", "Accepted");

    private final IMpesaService mpesaService;

    /**
     * Safaricom's STK callback.
     *
     * The body is never trusted: the service independently re-queries Safaricom
     * before it will mark anything paid. This endpoint only acknowledges receipt
     * so Safaricom stops retrying.
     */
    @PostMapping({"/callback", "/expresscallback"})
    public ResponseEntity<Map<String, Object>> expressCallback(@RequestBody ExpressCallback expressCallback) {
        log.info("Received M-Pesa Express callback");
        try {
            this.mpesaService.expressCallback(expressCallback);
        } catch (Exception exception) {
            // Acknowledge anyway. A retry storm from Safaricom helps nobody, and
            // the payment is reconciled by the query path regardless.
            log.error("M-Pesa Express callback could not be processed", exception);
        }
        return ResponseEntity.ok(ACKNOWLEDGEMENT);
    }

    /**
     * A second callback path that some Daraja apps are still pointed at. It used
     * to log the payload and do nothing, so any payment arriving here was never
     * credited. It now runs exactly the same handler as the primary path.
     */
    @PostMapping("/expresscallback2")
    public ResponseEntity<Map<String, Object>> expressCallbackAlternate(@RequestBody ExpressCallback expressCallback) {
        log.info("Received M-Pesa Express callback on the alternate path");
        return expressCallback(expressCallback);
    }

    @PostMapping({"/c2b/register"})
    public ResponseEntity<Void> c2bRegister() {
        log.info("c2bRegister ");
        this.mpesaService.c2bRegister();
        return new ResponseEntity(HttpStatus.NO_CONTENT);
    }

    @PostMapping({"/c2b/validation"})
    public void c2bValidation(@RequestBody C2BCallback c2BCallback) {
        log.info("Received M-Pesa C2B validation callback");
       // this.mpesaService.c2bCallback(c2BCallback);
    }

    /**
     * Paybill payments (customer pays to the paybill with the order's account
     * number). Unlike STK payments these cannot be re-checked with Safaricom,
     * so only Safaricom's network may reach this URL (nginx allowlist).
     *
     * Off by default (C2B_CONFIRMATIONS_ENABLED=false): the payment is still
     * recorded in tbl_paybill for staff to match by hand, but no order is
     * credited. Turn it on once the nginx allowlist is confirmed.
     */
    @PostMapping({"/c2b/confirmation"})
    public ResponseEntity<Map<String, Object>> c2bConfirmation(@RequestBody C2BCallback c2BCallback) {
        log.info("Received M-Pesa C2B confirmation callback (crediting orders: {})", c2bEnabled);
        try {
            if (c2bEnabled) {
                this.mpesaService.c2bCallback(c2BCallback);
            } else {
                this.mpesaService.c2bRecordOnly(c2BCallback);
            }
        } catch (Exception e) {
            // Still acknowledge: Safaricom retries a failed confirmation, and the
            // transaction id guard makes a retry safe, but a retry storm is not.
            log.error("Could not process paybill confirmation {}", c2BCallback.getTransID(), e);
        }
        return ResponseEntity.ok(Map.of("ResultCode", 0, "ResultDesc", "Accepted"));
    }

    @org.springframework.beans.factory.annotation.Value("${app.payments.c2b-enabled:false}")
    private boolean c2bEnabled;
}
