package com.wedora.modules.auth.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;

/**
 * Turns authentication results into logged-in HTTP sessions. Runs the session authentication strategy first
 * (changes the session id to prevent session fixation, registers the session, rotates the CSRF token), then stores
 * the security context.
 */
@Component
public class AuthenticatedSessionManager {

    private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private final SecurityContextRepository securityContextRepository;
    private final SessionRegistry sessionRegistry;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public AuthenticatedSessionManager(SessionAuthenticationStrategy sessionAuthenticationStrategy,
                                       SecurityContextRepository securityContextRepository,
                                       SessionRegistry sessionRegistry) {
        this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
        this.securityContextRepository = securityContextRepository;
        this.sessionRegistry = sessionRegistry;
    }

    public void establish(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
        SecurityContext context = securityContextHolderStrategy.createEmptyContext();
        context.setAuthentication(authentication);
        securityContextHolderStrategy.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }

    /**
     * Replaces the authentication of the current session after the password changed, so the stale first-login
     * state cannot linger: the user gets the normal authorities, a new session id and a new CSRF token, and every
     * <em>other</em> session of the same user is expired (they answer 401 on their next request).
     */
    public void refreshAfterPasswordChange(AuthenticatedUser user, HttpServletRequest request,
                                           HttpServletResponse response) {
        establish(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()), request, response);
        String currentSessionId = request.getSession().getId();
        sessionRegistry.getAllSessions(user, false).stream()
                .filter(session -> !session.getSessionId().equals(currentSessionId))
                .forEach(SessionInformation::expireNow);
    }
}
