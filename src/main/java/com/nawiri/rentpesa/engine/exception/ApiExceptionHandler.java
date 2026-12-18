package com.nawiri.rentpesa.engine.exception;

import jakarta.persistence.EntityNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Map;

import static org.springframework.http.HttpStatus.*;

@Slf4j
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {


    /**
     * Handle HttpMediaTypeNotSupportedException. This one triggers when JSON is invalid as well.
     *
     * @param ex      HttpMediaTypeNotSupportedException
     * @param headers HttpHeaders
     * @param status  HttpStatus
     * @param request WebRequest
     * @return the ApiError object
     */

    /**
     * Handle MethodArgumentNotValidException. Triggered when an object fails @Valid validation.
     *
     * Spring's ResponseEntityExceptionHandler already catches this one and would
     * otherwise answer with its own default error body, which does not match the
     * shape every other handler in this class returns. Overriding it here means a
     * @Valid failure on any endpoint gets the same ApiException JSON as everything
     * else, with one sub-error per invalid field naming what was wrong with it.
     *
     * @param ex      the MethodArgumentNotValidException that is thrown when @Valid validation fails
     * @param headers HttpHeaders
     * @param status  the resolved HTTP status (HttpStatusCode in Spring Framework 6 / Boot 3)
     * @param request WebRequest
     * @return the ApiError object
     */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ApiException apiError = new ApiException(BAD_REQUEST);
        apiError.setMessage("Validation failed");
        apiError.addValidationErrors(ex.getBindingResult().getFieldErrors());
        apiError.addValidationError(ex.getBindingResult().getGlobalErrors());
        return buildResponseEntity(apiError);
    }

    /**
     * Handles javax.validation.ConstraintViolationException. Thrown when @Validated fails.
     *
     * @param ex the ConstraintViolationException
     * @return the ApiError object
     */
    @ExceptionHandler(ConstraintViolationException.class)
    protected ResponseEntity<Object> handleConstraintViolation(
            ConstraintViolationException ex) {
        ApiException apiError = new ApiException(BAD_REQUEST);
        apiError.setMessage("Validation error1");
        return buildResponseEntity(apiError);
    }
    /**
     * Handles EntityExistsException. Created to encapsulate errors with more detail than javax.persistence.EntityNotFoundException.
     *
     * @param ex the EntityExistsException
     * @return the ApiError object
     */
    @ExceptionHandler(EntityExistsException.class)
    protected ResponseEntity<Object> handleEntityExistsException(
            EntityExistsException ex) {
        ApiException apiError = new ApiException(CONFLICT);
        apiError.setMessage(ex.getMessage());
        return buildResponseEntity(apiError);
    }

    /**
     * Handles AuthenticationException. Created to encapsulate errors with more detail than javax.persistence.EntityNotFoundException.
     *
     * @param ex the AuthenticationException
     * @return the ApiError object
     */
    @ExceptionHandler(AuthenticationException.class)
    protected ResponseEntity<Object> handleAuthenticationException(
            AuthenticationException ex) {
        ApiException apiError = new ApiException(UNAUTHORIZED);
        apiError.setMessage(ex.getMessage());
        return buildResponseEntity(apiError);
    }

    /**
     * Handles AuthenticationException. Created to encapsulate errors with more detail than javax.persistence.EntityNotFoundException.
     *
     * @param ex the AuthenticationException
     * @return the ApiError object
     */
    @ExceptionHandler(PaymentRequiredException.class)
    protected ResponseEntity<Object> handleAuthenticationException(
            PaymentRequiredException ex) {
        ApiException apiError = new ApiException(PAYMENT_REQUIRED);
        apiError.setMessage(ex.getMessage());
        return buildResponseEntity(apiError);
    }

    /**
     * Handles CustomUnprocessableEntityException. Created to encapsulate errors with more detail than javax.persistence.EntityNotFoundException.
     *
     * @param ex the CustomUnprocessableEntityException
     * @return the ApiError object
     */
    @ExceptionHandler(UnprocessableEntityException.class)
    protected ResponseEntity<Object> handleCustomUnprocessableEntityException(
            UnprocessableEntityException ex) {
        ApiException apiError = new ApiException(UNAUTHORIZED);
        apiError.setMessage(ex.getMessage());
        return buildResponseEntity(apiError);
    }

    /**
     * Handles BadCredentialsException. Created to encapsulate errors with more detail than javax.persistence.EntityNotFoundException.
     *
     * @param ex the BadCredentialsException
     * @return the ApiError object
     */
    @ExceptionHandler(BadCredentialsException.class)
    protected ResponseEntity<Object> handleBadCredentialsException(
            BadCredentialsException ex) {
        ApiException apiError = new ApiException(UNAUTHORIZED);
        apiError.setMessage(ex.getMessage());
        return buildResponseEntity(apiError);
    }

    /**
     * Handles BadRequestException. Created to encapsulate errors with more detail than javax.persistence.EntityNotFoundException.
     *
     * @param ex the BadRequestException
     * @return the ApiError object
     */
    @ExceptionHandler(BadRequestException.class)
    protected ResponseEntity<Object> handleBadCredentialsException(
            BadRequestException ex) {
        ApiException apiError = new ApiException(BAD_REQUEST);
        apiError.setMessage(ex.getMessage());
        return buildResponseEntity(apiError);
    }

    /**
     * Handle javax.persistence.EntityNotFoundException
     */
    @ExceptionHandler(EntityNotFoundException.class)
    protected ResponseEntity<Object> handleEntityNotFound(EntityNotFoundException ex) {
        return buildResponseEntity(new ApiException(HttpStatus.NOT_FOUND, ex.getMessage(), ZonedDateTime.now()));
    }

    /**
     * Handle DataIntegrityViolationException, inspects the cause for different DB causes.
     *
     * @param ex the DataIntegrityViolationException
     * @return the ApiError object
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    protected ResponseEntity<Object> handleDataIntegrityViolation(DataIntegrityViolationException ex,
                                                                  WebRequest request) {
        // The driver's own message names tables, columns and constraints, and for
        // a duplicate key it repeats the offending value. Log it, never return it.
        log.error("Data integrity violation on {}", request.getDescription(false), ex);

        if (ex.getCause() instanceof ConstraintViolationException) {
            return buildResponseEntity(new ApiException(HttpStatus.CONFLICT,
                    "That change conflicts with something already saved.", ZonedDateTime.now()));
        }
        return buildResponseEntity(new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                "We could not save that. Please try again.", ZonedDateTime.now()));
    }

    /**
     * Handle Exception, handle generic Exception.class
     *
     * @param ex the Exception
     * @return the ApiError object
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    protected ResponseEntity<Object> handleMethodArgumentTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                                      WebRequest request) {
        ApiException apiError = new ApiException(BAD_REQUEST);
        apiError.setMessage(String.format("The parameter '%s' of value '%s' could not be converted to type '%s'", ex.getName(), ex.getValue(), ex.getRequiredType().getSimpleName()));
        apiError.setDebugMessage(ex.getMessage());
        return buildResponseEntity(apiError);
    }


    /**
     * Handles Spring Security's AccessDeniedException. Thrown all over the
     * controllers and services (retailer, orders, settings, payments, users,
     * metrics, delivery zones, Lipa Mdogo Mdogo) for "signed in, but not
     * allowed to do this" - every one of those call sites writes its own
     * specific, user-facing message ("Only approved retailers can do this",
     * "Sign in again", "You can only view your own orders", and so on).
     *
     * Without this handler those all fell through to the catch-all below and
     * came back as a generic 500 "Something went wrong" - a real regression
     * introduced when that catch-all was added (2026-11-23), since nothing in
     * this class's own exception hierarchy walk matched AccessDeniedException
     * more specifically than plain Exception. A signed-in shopper hitting a
     * staff-only or not-yet-approved-retailer endpoint should see a clean 403
     * with the actual reason, not a 500 that looks like a server bug.
     *
     * @param ex the AccessDeniedException
     * @return a 403 ApiException carrying the exception's own message
     */
    @ExceptionHandler(EmailNotVerifiedException.class)
    protected ResponseEntity<Object> handleEmailNotVerified(EmailNotVerifiedException ex) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("httpStatus", FORBIDDEN.name());
        body.put("status", FORBIDDEN.value());
        body.put("message", ex.getMessage());
        body.put("emailVerificationRequired", true);
        body.put("email", ex.getEmail());
        body.put("timestamp", ZonedDateTime.now());
        return new ResponseEntity<>(body, FORBIDDEN);
    }

    @ExceptionHandler(AccessDeniedException.class)
    protected ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex) {
        ApiException apiError = new ApiException(FORBIDDEN);
        apiError.setMessage(ex.getMessage());
        return buildResponseEntity(apiError);
    }

    /**
     * Catch-all safety net. Every exception type above this is something the app
     * anticipated and has a specific, user-facing message for. Anything that reaches
     * here is NOT anticipated — a bug, not a validation failure — so it is always
     * logged with full context (so it can actually be found and fixed) and the
     * response never repeats the raw exception message back to the caller, since
     * that could leak internal details (a SQL fragment, a file path, a stack frame).
     *
     * @param ex the otherwise-unhandled Exception
     * @return a generic 500 ApiException; the real detail goes to the log only
     */
    @ExceptionHandler(Exception.class)
    protected ResponseEntity<Object> handleUncaught(Exception ex, WebRequest request) {
        log.error("Unhandled exception on {}", request.getDescription(false), ex);
        return buildResponseEntity(new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                "Something went wrong on our end. Please try again.", ZonedDateTime.now()));
    }

    private ResponseEntity<Object> buildResponseEntity(ApiException apiError) {
        return new ResponseEntity<>(apiError, apiError.getHttpStatus());
    }


//    @ExceptionHandler(value = {AuthenticationException.class})
//    public ResponseEntity<Object> handleAuthenticationException(AuthenticationException e){
//        ApiException apiException = new ApiException(e.getMessage(), HttpStatus.UNAUTHORIZED, ZonedDateTime.now(ZoneId.of("Z")));
//        return new ResponseEntity<>(apiException, HttpStatus.UNAUTHORIZED);
//    }
//
//    @ExceptionHandler(value = {BadRequestException.class})
//    public ResponseEntity<Object> handleBadRequestException(BadRequestException e){
//        ApiException apiException = new ApiException(e.getMessage(), HttpStatus.BAD_REQUEST, ZonedDateTime.now(ZoneId.of("Z")));
//        return new ResponseEntity<>(apiException, HttpStatus.BAD_REQUEST);
//    }
//
//    @ExceptionHandler(value = {EntityExistsException.class})
//    public ResponseEntity<Object> handleEntityExistsException(EntityExistsException e){
//        ApiException apiException = new ApiException(e.getMessage(), HttpStatus.CONFLICT, ZonedDateTime.now(ZoneId.of("Z")));
//        return new ResponseEntity<>(apiException, HttpStatus.CONFLICT);
//    }
//
//    @ExceptionHandler(value = {EntityNotFoundException.class})
//    public ResponseEntity<Object> handleEntityNotFoundException(EntityNotFoundException e){
//        ApiException apiException = new ApiException(e.getMessage(), HttpStatus.NOT_FOUND, ZonedDateTime.now(ZoneId.of("Z")));
//        return new ResponseEntity<>(apiException, HttpStatus.NOT_FOUND);
//    }
//
//    @ExceptionHandler(value = {UnprocessableEntityException.class})
//    public ResponseEntity<Object> handleUnprocessableEntityException(UnprocessableEntityException e){
//        ApiException apiException = new ApiException(e.getMessage(), HttpStatus.UNPROCESSABLE_ENTITY, ZonedDateTime.now(ZoneId.of("Z")));
//        return new ResponseEntity<>(apiException, HttpStatus.UNPROCESSABLE_ENTITY);
//    }
//
//    @ExceptionHandler(BadCredentialsException.class)
//    protected ResponseEntity<Object> handleBadCredentialsException(
//            BadCredentialsException ex) {
//        ApiException apiException = new ApiException(ex.getMessage(), UNAUTHORIZED, ZonedDateTime.now(ZoneId.of("Z")));
//        return new ResponseEntity<>(apiException, HttpStatus.UNPROCESSABLE_ENTITY);
//    }
//    @ExceptionHandler(PaymentRequiredException.class)
//    protected ResponseEntity<Object> handlePaymentRequiredException(
//            PaymentRequiredException ex) {
//        ApiException apiException = new ApiException(ex.getMessage(), PAYMENT_REQUIRED, ZonedDateTime.now(ZoneId.of("Z")));
//        return new ResponseEntity<>(apiException, PAYMENT_REQUIRED);
//    }

}
