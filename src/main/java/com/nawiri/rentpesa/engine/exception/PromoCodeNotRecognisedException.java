package com.nawiri.rentpesa.engine.exception;

/**
 * Thrown by {@link com.nawiri.rentpesa.engine.serviceimpl.PromoService} when a
 * shopper enters a promo code that does not exist at all, as distinct from one
 * that exists but is expired, not yet active, used up, or otherwise refused.
 *
 * It is a {@link BadRequestException} - the storefront sees the same 400 and
 * message it always has - but having its own type lets callers that care
 * specifically about "code not recognised" (the per-address brute-force
 * counter in PromoService.check()) check the exception's type instead of
 * matching against its message text, which would silently break the moment
 * that wording changes.
 */
public class PromoCodeNotRecognisedException extends BadRequestException {

    public PromoCodeNotRecognisedException(String message) {
        super(message);
    }
}
