package com.wedora.common.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Runs before every handler under the admin path, including unknown paths, and exposes the authorised
 * administrator to controllers through the {@link #ADMIN_ATTRIBUTE} request attribute.
 * CORS preflight requests carry no credentials by design and are passed on to Spring's CORS handling.
 */
public class AdminAccessInterceptor implements HandlerInterceptor {

    public static final String ADMIN_ATTRIBUTE = "com.wedora.security.adminIdentity";

    private final AdminAuthorizer authorizer;

    public AdminAccessInterceptor(AdminAuthorizer authorizer) {
        this.authorizer = authorizer;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (CorsUtils.isPreFlightRequest(request)) {
            return true;
        }
        request.setAttribute(ADMIN_ATTRIBUTE, authorizer.authorize(request));
        return true;
    }
}
