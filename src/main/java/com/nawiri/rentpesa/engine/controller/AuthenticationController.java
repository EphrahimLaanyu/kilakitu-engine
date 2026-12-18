package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.*;
import com.nawiri.rentpesa.engine.serviceimpl.AuthenticationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.nawiri.rentpesa.engine.entity.User;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.RequestParam;
import com.nawiri.rentpesa.engine.dto.ChangePasswordRequest;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;

@RestController
@RequestMapping("/api/kilakitu/v1/auth")
@RequiredArgsConstructor
@Slf4j
public class AuthenticationController {

    private final AuthenticationService authenticationService;

    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(
            @Valid @RequestBody RegisterRequest request
    ) {
        return ResponseEntity.ok(authenticationService.register(request));
    }

    @PostMapping("/verifyemail")
    public ResponseEntity<AuthenticationResponse> verifyEmail(
            @Valid @RequestBody VerifyEmailRequest request
    ) {
        return ResponseEntity.ok(authenticationService.verifyEmail(request));
    }

    @PostMapping("/resendcode")
    public ResponseEntity<String> resendCode(
            @RequestParam("email") String email) {
        log.info("resendCode {}", email);
        return ResponseEntity.ok(authenticationService.resendCode(email));
    }
    @PostMapping("/authenticate")
    public ResponseEntity<AuthenticationResponse> authenticate(
            @Valid @RequestBody AuthenticationRequest request
    ) {
        return ResponseEntity.ok(authenticationService.authenticate(request));
    }

    @PostMapping("/google")
    public ResponseEntity<AuthenticationResponse> authenticateWithGoogle(
            @RequestBody GoogleAuthRequest request
    ) {
        return ResponseEntity.ok(authenticationService.authenticateWithGoogle(request));
    }

    /**
     * Second step of sign-in, when the first step returned a challenge because
     * the device was not recognised. This is where the session is issued.
     */
    @PostMapping("/verifylogin")
    public ResponseEntity<AuthenticationResponse> verifyLogin(
            @Valid @RequestBody VerifyLoginRequest request
    ) {
        return ResponseEntity.ok(authenticationService.verifyLogin(request));
    }

    /**
     * Sends the sign-in code again for a challenge already under way, for when
     * the SMS is slow. Answers the same way whether or not a code actually went
     * out, and says how long until another may be asked for.
     */
    @PostMapping("/resendlogincode")
    public ResponseEntity<AuthenticationResponse> resendLoginCode(
            @Valid @RequestBody ResendLoginCodeRequest request
    ) {
        return ResponseEntity.ok(authenticationService.resendLoginCode(request));
    }

    @PostMapping("/refresh-token")
    public void refreshToken(
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {
        authenticationService.refreshToken(request, response);
    }

    /**
     * Change your own password while signed in. Requires the current one, so an
     * unattended signed-in browser cannot be used to take the account over.
     */
    @PostMapping("/changepassword")
    public ResponseEntity<BasicResponse> changePassword(
            Authentication authentication,
            @Valid @RequestBody ChangePasswordRequest request) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            throw new AccessDeniedException("Sign in again");
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(authenticationService.changePassword(
                        user, request.getOldPassword(), request.getNewPassword(), request.getConfirmPassword()));
    }

    @PostMapping({"/forgotpassword"})
    public ResponseEntity<BasicResponse> forgotPassword(
            @RequestBody(required = false) ForgotPasswordRequest body,
            @RequestParam(value = "email", required = false) String email,
            @RequestParam(value = "phone", required = false) String phone) {
        String identifier = (body != null && body.getEmail() != null && !body.getEmail().isBlank())
                ? body.getEmail()
                : ((email != null && !email.isBlank()) ? email : phone);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(authenticationService.forgotPassword(identifier));
    }

    @GetMapping("/reset-password/validate")
    public ResponseEntity<ResetTokenValidationResponse> validateResetToken(
            @RequestParam(value = "token", required = false) String token) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(authenticationService.validatePasswordResetToken(token));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<BasicResponse> resetPassword(
            @Valid @RequestBody ResetPasswordRequest request) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(authenticationService.resetPassword(request));
    }

    @PostMapping({"/recoverpasswordweb"})
    public ResponseEntity<BasicResponse> recoverPasswordWeb(@Valid @RequestBody PasswordRecoveryRequest request) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(authenticationService.recoverPasswordWeb(
                        request.identifier(),
                        request.otp(),
                        request.newpassword(),
                        request.confirmpassword()
                ));
    }

}
