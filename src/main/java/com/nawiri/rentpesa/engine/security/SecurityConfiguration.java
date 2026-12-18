package com.nawiri.rentpesa.engine.security;

import com.nawiri.rentpesa.engine.dto.Role;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.OPTIONS;
import static org.springframework.http.HttpMethod.PATCH;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
@EnableMethodSecurity
public class SecurityConfiguration {

    private final AuthenticationFilter jwtAuthFilter;
    private final AuthenticationProvider authenticationProvider;
    private final LogoutHandler logoutHandler;

    /**
     * Browser origins allowed to call the API, comma-separated. Set
     * CORS_ALLOWED_ORIGINS on a new host instead of editing code.
     */
    @Value("${app.cors.allowed-origins:http://localhost:3000,http://localhost:3001,http://localhost:4200,http://localhost:4201,http://localhost:4300,https://kilakitu.co.ke,https://www.kilakitu.co.ke,https://admin.kilakitu.co.ke}")
    private String allowedOrigins;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(
                        // FIRST, because the rules below are first-match-wins and
                        // "/api/kilakitu/v1/auth/**" is permitAll for registration
                        // and sign-in. Changing a password must not be public, so
                        // it has to be matched before that line is reached.
                        auth -> auth.requestMatchers(OPTIONS, "/**").permitAll()
                                .requestMatchers(POST, "/api/kilakitu/v1/auth/changepassword").authenticated()
                                .requestMatchers(
                                        "/api/kilakitu/v1/auth/**",
                                        // Product photographs are public: a shopper
                                        // browsing the catalogue is not signed in.
                                        "/api/kilakitu/v1/media/**",
                                        // Without this a missing image answers 403
                                        // instead of 404, which sends whoever is
                                        // debugging it hunting for a permissions
                                        // fault that does not exist. Boot's error
                                        // body carries no detail by default.
                                        "/error",
                                        // Load balancer / systemd / uptime probes. Only
                                        // health is exposed (see management.* in
                                        // application.yml) and it reports no details.
                                        "/actuator/health",
                                        "/actuator/health/**",
                                        "/api/kilakitu/v1/utils/**",
                                        "/api/kilakitu/v1/extras/**",
                                        "/api/kilakitu/v1/order/saveIncognito/**",
                                        "/api/kilakitu/v1/order/saveIncognitoCash/**",
                                        "/api/kilakitu/v1/order/paymentstatus/**",
                                        "/api/kilakitu/v1/order/track",
                                        "/api/kilakitu/v1/mps/callback",
                                        "/api/kilakitu/v1/mps/expresscallback",
                                        "/api/kilakitu/v1/mps/expresscallback2",
                                        "/api/kilakitu/v1/mps/c2b/validation",
                                        "/api/kilakitu/v1/mps/c2b/confirmation",
                                        // Paystack card-only flow: webhook verifies HMAC-SHA512 signature,
                                        // initialize checks JWT ownership or guest paybillRef, verify queries Paystack API.
                                        "/api/kilakitu/v1/payment/paystack/webhook",
                                        "/api/kilakitu/v1/payment/paystack/initialize",
                                        "/api/kilakitu/v1/payment/paystack/verify",
                                        // Dev-only payment simulator (controller bean only exists under 'dev'/'local' profiles).
                                        "/api/kilakitu/v1/dev/payments/**",
                                        "/v2/api-docs",
                                        "/v3/api-docs",
                                        "/v3/api-docs/**",
                                        "/swagger-resources",
                                        "/swagger-resources/**",
                                        "/configuration/ui",
                                        "/configuration/security",
                                        "/swagger-ui/**",
                                        "/webjars/**",
                                        "/swagger-ui.html",
                                        // The live-update handshake itself. Real auth happens
                                        // inside the STOMP CONNECT frame (see
                                        // WebSocketAuthInterceptor) because a browser's
                                        // WebSocket/SockJS handshake cannot carry a custom
                                        // Authorization header the way an ordinary request can.
                                        "/ws/**"
                                ).permitAll()
                                // The cart, open to guests on purpose: a shopper fills a
                                // basket before they sign in, and demanding an account
                                // first is how carts get abandoned. A guest cart is
                                // protected by a 32-byte random token, not by this
                                // matcher; an account cart is reachable only with that
                                // account's JWT, which CartServiceImpl enforces. /claim
                                // is the exception - it checks for a signed-in account
                                // itself and answers 401 without one.
                                .requestMatchers("/api/kilakitu/v1/cart", "/api/kilakitu/v1/cart/**").permitAll()
                                // Retailer credit. Staff decide who gets credit and
                                // how much, so /admin is ADMIN/MANAGER; the rest acts
                                // only on the caller's own account and needs a sign-in.
                                // Neither may ever fall through to a broader rule.
                                .requestMatchers("/api/kilakitu/v1/retailer/admin/**")
                                        .hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                .requestMatchers("/api/kilakitu/v1/retailer/**").authenticated()
                                // GET only. The write endpoints below change what
                                // customers are charged, so they are staff-only.
                                // Payment records carry amounts, phone numbers and
                                // M-Pesa receipts. Signed in at minimum; the
                                // controller then decides staff-vs-own.
                                .requestMatchers("/api/kilakitu/v1/payment/**").authenticated()
                                // Shop settings decide when anyone is warned to
                                // reorder and whether customers are notified.
                                // Signed in here; the controller requires ADMIN
                                // to write.
                                .requestMatchers("/api/kilakitu/v1/settings", "/api/kilakitu/v1/settings/**").authenticated()

                                // Timed deals, promo codes, watchlist, overview (V16).
                                // The deals page and the promo "Apply" button are
                                // for shoppers; everything under /admin, and the
                                // overview, is staff-only; the watchlist acts on the
                                // signed-in account only. /watchlist/admin must be
                                // matched before /watchlist/**.
                                .requestMatchers(GET, "/api/kilakitu/v1/deal/active",
                                                 "/api/kilakitu/v1/checkout/options").permitAll()
                                .requestMatchers(POST, "/api/kilakitu/v1/promo/quote").permitAll()
                                .requestMatchers("/api/kilakitu/v1/deal/admin", "/api/kilakitu/v1/deal/admin/**",
                                                 "/api/kilakitu/v1/promo/admin", "/api/kilakitu/v1/promo/admin/**",
                                                 "/api/kilakitu/v1/watchlist/admin/**",
                                                 "/api/kilakitu/v1/overview")
                                        .hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                .requestMatchers("/api/kilakitu/v1/watchlist", "/api/kilakitu/v1/watchlist/**").authenticated()

                                .requestMatchers(GET, "/api/kilakitu/v1/delivery/zones").permitAll()
                                .requestMatchers("/api/kilakitu/v1/delivery/zones/manage",
                                                 "/api/kilakitu/v1/delivery/zones/manage/**")
                                        .hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                .requestMatchers(GET, "/api/kilakitu/v1/review/summary").permitAll()
                                .requestMatchers(GET, "/api/kilakitu/v1/review/findAll").hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                .requestMatchers(POST, "/api/kilakitu/v1/review/visibility").hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                // Both now require a signed-in account and act on
                                // that account's own phone number. Left open, anyone
                                // could file a credit application in a stranger's
                                // name, or ask whether a given number holds credit.
                                // Self-service profile endpoints for any signed-in customer or staff account.
                                // Must appear BEFORE the broader /api/kilakitu/v1/user/** ADMIN/MANAGER rule.
                                .requestMatchers(GET, "/api/kilakitu/v1/user/profile").authenticated()
                                .requestMatchers(PATCH, "/api/kilakitu/v1/user/profile").authenticated()
                                .requestMatchers(PUT, "/api/kilakitu/v1/user/profile").authenticated()
                                .requestMatchers(POST, "/api/kilakitu/v1/lipamdogo/save").authenticated()
                                .requestMatchers(GET, "/api/kilakitu/v1/lipamdogo/findByPhone").authenticated()
                                .requestMatchers(
                                        "/api/kilakitu/v1/lipamdogo/items",
                                        "/api/kilakitu/v1/lipamdogo/approvereject",
                                        "/api/kilakitu/v1/mps/c2b/register",
                                        "/api/kilakitu/v1/metrics/**",
                                        "/api/kilakitu/v1/user/**",
                                        "/api/kilakitu/v1/order/findAll",
                                        "/api/kilakitu/v1/order/findAllByStatus",
                                        "/api/kilakitu/v1/order/fulfilment",
                                        "/api/kilakitu/v1/order/delivery/confirm",
                                        "/api/kilakitu/v1/order/delivery/override",
                                        "/api/kilakitu/v1/order/delivery/resend",
                                        "/api/kilakitu/v1/order/fulfilmentstatuses",
                                        "/api/kilakitu/v1/order/statushistory",
                                        "/api/kilakitu/v1/order/orderlogs",
                                        "/api/kilakitu/v1/order/items"
                                ).hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                // The unfiltered product lists include products awaiting
                                // approval and deleted ones. They exist for the admin's
                                // product table; the storefront uses findAllApproved.
                                // Before the broad GET permit below, or it would win.
                                .requestMatchers(GET,
                                        "/api/kilakitu/v1/product/findAll",
                                        "/api/kilakitu/v1/product/findAllPagination"
                                ).hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                .requestMatchers(GET,
                                        "/api/kilakitu/v1/product/**",
                                        "/api/kilakitu/v1/productcategory/**",
                                        "/api/kilakitu/v1/classification/**",
                                        "/api/kilakitu/v1/blog/**"
                                ).permitAll()
                                .requestMatchers(POST,
                                        "/api/kilakitu/v1/product/**",
                                        "/api/kilakitu/v1/productcategory/**",
                                        "/api/kilakitu/v1/classification/**",
                                        "/api/kilakitu/v1/blog/**"
                                ).hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                .requestMatchers(PUT,
                                        "/api/kilakitu/v1/product/**",
                                        "/api/kilakitu/v1/productcategory/**",
                                        "/api/kilakitu/v1/classification/**",
                                        "/api/kilakitu/v1/blog/**"
                                ).hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                .requestMatchers(DELETE,
                                        "/api/kilakitu/v1/product/**",
                                        "/api/kilakitu/v1/productcategory/**",
                                        "/api/kilakitu/v1/classification/**",
                                        "/api/kilakitu/v1/blog/**"
                                ).hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                // No controller serves /api/v1/management, so this is
                                // staff-only cover for a path that does not exist yet.
                                //
                                // Four finer rules used to sit below this line, granting
                                // GET to ADMIN_READ, POST to ADMIN_CREATE and so on. All
                                // four were dead three times over, and the combination
                                // was a trap rather than a feature:
                                //
                                //  1. Matching is first-match-wins, so this broader line
                                //     answered every management request before they ran.
                                //  2. Nothing serves that path, so nothing reached them.
                                //  3. User.getAuthorities() returns only the bare role
                                //     name - "ADMIN" - so NOBODY holds an authority
                                //     called ADMIN_READ. Had the ordering been corrected,
                                //     every request would have been refused, with the
                                //     cause invisible: the right staff member, with the
                                //     right role, denied by a permission no account has.
                                //
                                // If a management API is added, grant authorities before
                                // checking them: Role.getAuthorities() builds the
                                // permission list but is never called, and it prefixes
                                // roles with "ROLE_" while every rule in this file checks
                                // the bare name. Reconcile those two before relying on it.
                                .requestMatchers("/api/v1/management/**").hasAnyAuthority(Role.ADMIN.name(), Role.MANAGER.name())
                                .anyRequest().authenticated()
                )
                .sessionManagement(sess -> sess.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            response.setStatus(HttpStatus.UNAUTHORIZED.value());
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.getWriter().write(
                                    "{\"httpStatus\":\"UNAUTHORIZED\",\"status\":401,\"message\":\"Unauthorized or expired token\"}"
                            );
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            response.setStatus(HttpStatus.FORBIDDEN.value());
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.getWriter().write(
                                    "{\"httpStatus\":\"FORBIDDEN\",\"status\":403,\"message\":\"Access denied\"}"
                            );
                        })
                )
                .authenticationProvider(authenticationProvider)
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                // Signing out revokes the token, which matters most on a shared
                // computer. It was wired to /api/v1/auth/logout while every other
                // endpoint lives under /api/kilakitu/v1, so the one path a client
                // would naturally call answered 404 and the token stayed valid for
                // its full life. Both are accepted now: the correct one, and the
                // old one in case anything already speaks it.
                .logout(logout -> logout
                        .logoutRequestMatcher(new OrRequestMatcher(
                                new AntPathRequestMatcher("/api/kilakitu/v1/auth/logout", "POST"),
                                new AntPathRequestMatcher("/api/v1/auth/logout", "POST")))
                        .permitAll()
                        .addLogoutHandler(logoutHandler)
                        .logoutSuccessHandler((request, response, authentication) -> SecurityContextHolder.clearContext()));

        return http.build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
