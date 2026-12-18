package com.nawiri.rentpesa.engine.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.context.request.WebRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Pins the exact regression found 2026-11-23: adding the catch-all
 * {@code @ExceptionHandler(Exception.class)} silently swallowed every
 * {@code AccessDeniedException} thrown anywhere in the app (retailer, orders,
 * settings, payments, users, metrics, delivery zones, Lipa Mdogo Mdogo) and
 * answered with a generic 500 instead of a 403 carrying the real reason.
 *
 * Nothing else in the suite calls {@link ApiExceptionHandler} through actual
 * HTTP dispatch (every existing retailer/service test calls the service layer
 * directly and asserts on the thrown Java exception type, never on the HTTP
 * status an API caller would actually see), which is exactly why this one
 * went unnoticed until a real client hit it.
 */
class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    @DisplayName("AccessDeniedException answers 403 with its own message, not the generic 500")
    void accessDeniedBecomesForbidden() {
        ResponseEntity<Object> response = handler.handleAccessDenied(
                new AccessDeniedException("Only approved retailers can do this"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ApiException body = (ApiException) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(body.getMessage()).isEqualTo("Only approved retailers can do this");
    }

    @Test
    @DisplayName("a genuinely unanticipated exception still gets the generic 500, never its raw message")
    void uncaughtStillFallsBackToGeneric500() {
        WebRequest request = mock(WebRequest.class);
        when(request.getDescription(anyBoolean())).thenReturn("uri=/api/kilakitu/v1/retailer/me");

        ResponseEntity<Object> response = handler.handleUncaught(
                new IllegalStateException("npe at line 42, column internals leaked"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        ApiException body = (ApiException) response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getMessage()).isEqualTo("Something went wrong on our end. Please try again.");
    }
}
