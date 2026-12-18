package com.nawiri.rentpesa.engine.exception;

/**
 * Thrown when a user supplies valid credentials on login but their email
 * address has not been verified yet (status == -1).
 */
public class EmailNotVerifiedException extends RuntimeException {
    private final String email;

    public EmailNotVerifiedException(String message, String email) {
        super(message);
        this.email = email;
    }

    public String getEmail() {
        return email;
    }
}
