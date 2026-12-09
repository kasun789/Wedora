package com.wedora.config;

import com.wedora.common.api.ApiPaths;
import com.wedora.common.security.ProblemDetailAccessDeniedHandler;
import com.wedora.common.security.ProblemDetailAuthenticationEntryPoint;
import com.wedora.common.security.ProblemResponseWriter;
import com.wedora.modules.auth.security.AuthenticatedUser;
import com.wedora.modules.auth.security.CustomerAuthenticationProvider;
import com.wedora.modules.auth.security.CustomerUserDetailsService;
import com.wedora.modules.auth.security.LoginThrottleProperties;
import com.wedora.modules.auth.security.PasswordPolicyProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.RegisterSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * The application's single security configuration.
 *
 * <ul>
 *   <li><b>Sessions:</b> server-side HttpSession; the browser only holds an HttpOnly session cookie. No tokens are
 *       issued and nothing is kept in localStorage. Cookie name, SameSite, Secure and timeout are configured under
 *       {@code server.servlet.session} per profile.</li>
 *   <li><b>CSRF:</b> enabled for every state-changing request. The token cookie is HttpOnly and the client obtains
 *       the token to send in {@code X-XSRF-TOKEN} from {@code GET /api/v1/auth/csrf}.</li>
 *   <li><b>Authorisation:</b> deny by default; only the rules listed below are open.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties({LoginThrottleProperties.class, PasswordPolicyProperties.class, CorsProperties.class})
public class SecurityConfig {

    private static final String LOGOUT_URL = ApiPaths.V1 + "/auth/logout";

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new DelegatingSecurityContextRepository(
                new RequestAttributeSecurityContextRepository(), new HttpSessionSecurityContextRepository());
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository(ServerProperties serverProperties) {
        boolean secure = Boolean.TRUE.equals(serverProperties.getServlet().getSession().getCookie().getSecure());
        CookieCsrfTokenRepository repository = new CookieCsrfTokenRepository();
        repository.setHeaderName("X-XSRF-TOKEN");
        repository.setCookieCustomizer(cookie -> cookie.path("/").secure(secure).sameSite("Lax"));
        return repository;
    }

    /** Tracks the sessions of each user, so that all other sessions can be ended after a password change. */
    @Bean
    SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    /** Lets the registry forget sessions the container destroys or whose id changes. */
    @Bean
    HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }

    /** Applied after a manual login: new session id (fixation protection), registration, and a fresh CSRF token. */
    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy(CsrfTokenRepository csrfTokenRepository,
                                                                SessionRegistry sessionRegistry) {
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(),
                new RegisterSessionAuthenticationStrategy(sessionRegistry),
                new CsrfAuthenticationStrategy(csrfTokenRepository),
                (authentication, request, response) -> {
                    CsrfToken token = csrfTokenRepository.generateToken(request);
                    csrfTokenRepository.saveToken(token, request, response);
                }));
    }

    @Bean
    CustomerAuthenticationProvider customerAuthenticationProvider(CustomerUserDetailsService userDetailsService,
                                                                  PasswordEncoder passwordEncoder) {
        return new CustomerAuthenticationProvider(userDetailsService, passwordEncoder);
    }

    @Bean
    AuthenticationManager authenticationManager(CustomerAuthenticationProvider provider) {
        return new ProviderManager(provider);
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(CorsProperties corsProperties) {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration(ApiPaths.BASE + "/**", CorsPolicy.forApi(corsProperties));
        return source;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityContextRepository securityContextRepository,
                                            CsrfTokenRepository csrfTokenRepository,
                                            CorsConfigurationSource corsConfigurationSource,
                                            ProblemDetailAuthenticationEntryPoint entryPoint,
                                            ProblemDetailAccessDeniedHandler accessDeniedHandler,
                                            SessionRegistry sessionRegistry, ProblemResponseWriter problemWriter,
                                            ServerProperties serverProperties) throws Exception {
        String sessionCookieName = serverProperties.getServlet().getSession().getCookie().getName();

        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                        // Admin routes are deny-all until authorization is implemented, so CSRF must not mask
                        // the unauthenticated response from that boundary.
                        .ignoringRequestMatchers(ApiPaths.ADMIN + "/**"))
                .securityContext(context -> context.securityContextRepository(securityContextRepository))
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                        .sessionFixation(fixation -> fixation.changeSessionId())
                        // Unlimited sessions per user (a couple shares one account); the registry is used to expire
                        // sessions on purpose, e.g. after a password change.
                        .sessionConcurrency(concurrency -> concurrency
                                .maximumSessions(-1)
                                .sessionRegistry(sessionRegistry)
                                .expiredSessionStrategy(event -> problemWriter.write(event.getRequest(),
                                        event.getResponse(), HttpStatus.UNAUTHORIZED, "Unauthorized",
                                        "The session has ended. Please log in again."))))
                // The API never redirects back to a saved request, and saving one would create sessions for anonymous callers.
                .requestCache(cache -> cache.disable())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .logout(logout -> logout
                        .logoutUrl(LOGOUT_URL)
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies(sessionCookieName)
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .authorizeHttpRequests(authorize -> authorize
                        // Operations and documentation (documentation endpoints only exist in dev and test).
                        .requestMatchers("/actuator/health/**", "/actuator/health").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/error").permitAll()
                        // Authentication endpoints.
                        .requestMatchers(HttpMethod.GET, ApiPaths.V1 + "/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, ApiPaths.V1 + "/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, ApiPaths.V1 + "/auth/me").authenticated()
                        // Open to both normal sessions and sessions that must still change a temporary password.
                        .requestMatchers(HttpMethod.POST, ApiPaths.V1 + "/auth/change-password")
                        .hasAnyAuthority(AuthenticatedUser.ROLE_CUSTOMER, AuthenticatedUser.PASSWORD_CHANGE_REQUIRED)
                        // Administrator functionality has no authentication yet: denied to everyone until RBAC (WED-007).
                        .requestMatchers(ApiPaths.ADMIN + "/**").denyAll()
                        // Ordinary customer functionality. Sessions that must still change a temporary password
                        // hold only PASSWORD_CHANGE_REQUIRED and are therefore refused here.
                        .requestMatchers(ApiPaths.V1 + "/**").hasRole("CUSTOMER")
                        .anyRequest().denyAll());

        return http.build();
    }

    private static final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

        private final CsrfTokenRequestHandler xorHandler = new XorCsrfTokenRequestAttributeHandler();
        private final CsrfTokenRequestHandler plainHandler = new CsrfTokenRequestAttributeHandler();

        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response,
                           Supplier<CsrfToken> deferredCsrfToken) {
            xorHandler.handle(request, response, deferredCsrfToken);
        }

        @Override
        public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
            return StringUtils.hasText(request.getHeader(csrfToken.getHeaderName()))
                    ? plainHandler.resolveCsrfTokenValue(request, csrfToken)
                    : xorHandler.resolveCsrfTokenValue(request, csrfToken);
        }
    }
}
