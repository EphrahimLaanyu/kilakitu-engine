package com.nawiri.rentpesa.engine.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name="tbl_token")
public class Token {
    @Id
    @GeneratedValue
    public Integer id;

    /**
     * The JWT itself. Was varchar(255): fine while only access tokens were
     * stored, but a refresh token carries an extra claim and grows with the
     * email inside it, and from about 38 characters of email it no longer
     * fit - sign-in answered 500. See V12.
     */
    @Column(unique = true, length = 2048)
    public String token;

    @Enumerated(EnumType.STRING)
    @Builder.Default
    public TokenType tokentype = TokenType.BEARER;

    public boolean revoked;

    public boolean expired;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "userid")
    public User user;

    /**
     * Groups the access token and the refresh token issued by one sign-in.
     *
     * Signing out revokes every row sharing this value, so the refresh token
     * dies with the access token it came with. Null on rows written before
     * V11; those are treated as a session of one.
     */
    @Column(length = 64)
    public String sessionid;
}
