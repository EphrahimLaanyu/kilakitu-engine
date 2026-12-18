package com.nawiri.rentpesa.engine.entity;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.nawiri.rentpesa.engine.dto.Role;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;

@Entity
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_user")
public class User implements UserDetails {
    @Id
    @GeneratedValue
    private int id;
    private String name;
    /** Kept in sync with name by the service layer: name = (firstname + " " + lastname).trim(). */
    private String firstname;
    private String lastname;
    private String email;
    private String phone;
    @Builder.Default
    @Column(name = "phone_verified", nullable = false)
    private Boolean phoneVerified = false;
    @Column(name = "default_delivery_address", length = 255)
    private String defaultDeliveryAddress;
    @JsonIgnore
    private String password;
    private String roles;
    @JsonIgnore
    private String otp;
    @JsonIgnore
    private Timestamp otpExpiresAt;
    private String paybillref;
    @JsonIgnore
    private String otpforgotpassword;
    @JsonIgnore
    private Timestamp otpForgotPasswordExpiresAt;

    /**
     * Wrong attempts against the current verification code. Boxed rather than
     * primitive so rows that existed before this column read back as null
     * instead of failing to load.
     */
    @JsonIgnore
    private Integer otpAttempts;

    /** When the current verification code was last sent, for resend throttling. */
    @JsonIgnore
    private Timestamp otpLastSentAt;

    @JsonIgnore
    private Integer otpForgotPasswordAttempts;

    @JsonIgnore
    private Timestamp otpForgotPasswordLastSentAt;

    /**
     * Hashed sign-in code, used when someone signs in from a device we have not
     * seen before. Kept separate from the signup code so verifying an account
     * and signing in cannot interfere with one another.
     */
    @JsonIgnore
    private String logincode;

    @JsonIgnore
    private Timestamp logincodeExpiresAt;

    @JsonIgnore
    private Integer logincodeAttempts;

    @JsonIgnore
    private Timestamp logincodeLastSentAt;
    private int lipamdogomdogo;
    @Enumerated(EnumType.STRING)
    private Role role;
    @JsonFormat(pattern="dd MMMM yyyy")
    private Timestamp datecreated;
    private int status;

    /*
     * The retailer (wholesale-on-credit) side of an account: V13 and V14.
     *
     * Read here, written only by RetailerRepository's targeted UPDATEs, hence
     * insertable/updatable = false. This entity is saved whole by every sign-in,
     * code resend and password change - and cascaded from every Order - from a
     * copy loaded at the start of that request. Had these been ordinary columns,
     * a customer signing in at the moment staff approved them would have put
     * their status back to PENDING, and a limit raised mid-request would have
     * been silently undone.
     *
     * Not serialised: this entity is the sign-in response and the admin's user
     * list. Retailer details travel in RetailerServiceImpl's DTOs instead.
     */
    @JsonIgnore
    @Column(name = "retailerstatus", length = 20, insertable = false, updatable = false)
    private String retailerstatus;

    @JsonIgnore
    @Column(name = "creditlimit", insertable = false, updatable = false)
    private Integer creditlimit;

    @JsonIgnore
    @Column(name = "retailerappliedat", insertable = false, updatable = false)
    private Timestamp retailerappliedat;

    @JsonIgnore
    @Column(name = "retailerapprovedat", insertable = false, updatable = false)
    private Timestamp retailerapprovedat;

    @JsonIgnore
    @Column(name = "retailerapprovedby", length = 150, insertable = false, updatable = false)
    private String retailerapprovedby;

    @JsonIgnore
    @Column(name = "retailerbusiness", length = 150, insertable = false, updatable = false)
    private String retailerbusiness;

    @JsonIgnore
    @Column(name = "retailernote", length = 255, insertable = false, updatable = false)
    private String retailernote;

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority(role == null ? Role.USER.name() : role.name()));
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return status == 1;
    }

    /** Never serialises as null; defaults to false until SMS verification is completed. */
    public boolean getPhoneVerified() {
        return Boolean.TRUE.equals(phoneVerified);
    }
}
