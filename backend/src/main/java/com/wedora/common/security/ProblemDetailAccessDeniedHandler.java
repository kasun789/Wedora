package com.wedora.common.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;

/** Answers authenticated-but-not-permitted requests and CSRF failures with a 403 problem detail. */
@Component
public class ProblemDetailAccessDeniedHandler implements AccessDeniedHandler {

    private final ProblemResponseWriter writer;

    public ProblemDetailAccessDeniedHandler(ProblemResponseWriter writer) {
        this.writer = writer;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
            throws IOException {
        if (ex instanceof CsrfException) {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !authentication.isAuthenticated()
                    || authentication instanceof AnonymousAuthenticationToken) {
                if ("/api/v1/auth/login".equals(request.getRequestURI())) {
                    writer.write(request, response, HttpStatus.FORBIDDEN, "Forbidden",
                            "Invalid or missing CSRF token.");
                    return;
                }
                writer.write(request, response, HttpStatus.UNAUTHORIZED, "Unauthorized",
                        "Authentication is required.");
                return;
            }
        }
        String detail = ex instanceof CsrfException
                ? "Invalid or missing CSRF token."
                : "You are not allowed to perform this operation.";
        writer.write(request, response, HttpStatus.FORBIDDEN, "Forbidden", detail);
    }
}
