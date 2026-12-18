package com.nawiri.rentpesa.engine.entity;

public enum TokenType {
    /**
     * An access token: what a client sends as `Authorization: Bearer ...` on
     * every request. AuthenticationFilter accepts only this kind.
     */
    BEARER,

    /**
     * A refresh token: exchanged at /auth/refresh-token for a new access
     * token, and never accepted as one.
     *
     * These used not to be stored at all, which is why signing out could not
     * end them - see V11__token_sessions.sql.
     */
    REFRESH
}
