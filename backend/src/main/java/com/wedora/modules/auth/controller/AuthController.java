package com.wedora.modules.auth.controller;

import com.wedora.common.api.ApiPaths;
import com.wedora.common.api.ApiResponse;
import com.wedora.modules.auth.dto.AuthenticatedUserResponse;
import com.wedora.modules.auth.dto.ChangePasswordRequest;
import com.wedora.modules.auth.dto.CsrfTokenResponse;
import com.wedora.modules.auth.dto.LoginRequest;
import com.wedora.modules.auth.security.AuthenticatedSessionManager;
import com.wedora.modules.auth.security.AuthenticatedUser;
import com.wedora.modules.auth.service.CustomerAuthenticationService;
import com.wedora.modules.auth.service.PasswordChangeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authentication endpoints. Logout ({@code POST /api/v1/auth/logout}) is handled by Spring Security's logout filter,
 * configured in SecurityConfig, and is documented in OpenApiConfig.
 */
@RestController
@RequestMapping(ApiPaths.V1 + "/auth")
@Tag(name = "Authentication", description = "Session-based customer authentication.")
public class AuthController {

    private final CustomerAuthenticationService authenticationService;
    private final PasswordChangeService passwordChangeService;
    private final AuthenticatedSessionManager sessionManager;
    private final CsrfTokenRepository csrfTokenRepository;

    public AuthController(CustomerAuthenticationService authenticationService,
                          PasswordChangeService passwordChangeService, AuthenticatedSessionManager sessionManager,
                          CsrfTokenRepository csrfTokenRepository) {
        this.authenticationService = authenticationService;
        this.passwordChangeService = passwordChangeService;
        this.sessionManager = sessionManager;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    @GetMapping("/csrf")
    @Operation(summary = "Get the CSRF token",
            description = "Returns the token to send in the named header on every POST/PUT/PATCH/DELETE request, "
                    + "including login and logout. Fetch a new one after login and after logout.")
    public ApiResponse<CsrfTokenResponse> csrfToken(HttpServletRequest request, HttpServletResponse response) {
        CsrfToken repositoryToken = csrfTokenRepository.loadToken(request);
        if (repositoryToken == null) {
            repositoryToken = csrfTokenRepository.generateToken(request);
            csrfTokenRepository.saveToken(repositoryToken, request, response);
        }
        return ApiResponse.of(new CsrfTokenResponse(repositoryToken.getHeaderName(), repositoryToken.getToken()));
    }

    @PostMapping("/login")
    @Operation(summary = "Log in a customer",
            description = "Authenticates with e-mail and password and starts a session (HttpOnly cookie). "
                    + "When mustChangePassword is true the session only allows the password-change workflow.")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", ref = "#/components/responses/BadRequest")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", ref = "#/components/responses/Unauthorized")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", ref = "#/components/responses/Forbidden")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429", ref = "#/components/responses/TooManyRequests")
    public ApiResponse<AuthenticatedUserResponse> login(@Valid @RequestBody LoginRequest request,
                                                        HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        Authentication authentication = authenticationService.authenticate(
                request.email(), request.password(), httpRequest.getRemoteAddr());
        sessionManager.establish(authentication, httpRequest, httpResponse);
        return ApiResponse.of(AuthenticatedUserResponse.from((AuthenticatedUser) authentication.getPrincipal()));
    }

    @PostMapping("/change-password")
    @Operation(summary = "Change the logged-in user's password",
            description = "Used for the mandatory first-login change of a temporary password and for voluntary changes. "
                    + "Verifies the current password, applies the password policy, and refreshes the session: the "
                    + "restriction is lifted without logging in again, the session id and CSRF token change, and all "
                    + "other sessions of the user end. Fetch a new CSRF token afterwards.")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", ref = "#/components/responses/BadRequest")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", ref = "#/components/responses/Unauthorized")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", ref = "#/components/responses/Forbidden")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", ref = "#/components/responses/Conflict")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429", ref = "#/components/responses/TooManyRequests")
    public ApiResponse<AuthenticatedUserResponse> changePassword(
            @Valid @RequestBody ChangePasswordRequest request, @AuthenticationPrincipal AuthenticatedUser user,
            HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        AuthenticatedUser refreshed = passwordChangeService.changePassword(user, request, httpRequest.getRemoteAddr());
        sessionManager.refreshAfterPasswordChange(refreshed, httpRequest, httpResponse);
        return ApiResponse.of(AuthenticatedUserResponse.from(refreshed));
    }

    @GetMapping("/me")
    @Operation(summary = "Get the current user",
            description = "Returns the account of the logged-in user, taken from the session; never from request parameters.")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", ref = "#/components/responses/Unauthorized")
    public ApiResponse<AuthenticatedUserResponse> currentUser(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.of(AuthenticatedUserResponse.from(user));
    }
}
