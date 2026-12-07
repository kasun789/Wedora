package com.wedora.modules.customer.controller;

import com.wedora.common.api.ApiPaths;
import com.wedora.common.api.ApiResponse;
import com.wedora.common.security.AdminAccessInterceptor;
import com.wedora.common.security.AdminIdentity;
import com.wedora.modules.customer.dto.CreateCustomerRequest;
import com.wedora.modules.customer.dto.CustomerCreationResponse;
import com.wedora.modules.customer.service.CustomerAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Administrator endpoints for customer accounts. Access is enforced by {@link AdminAccessInterceptor}. */
@RestController
@RequestMapping(ApiPaths.ADMIN + "/customers")
@Tag(name = "Admin - Customers", description = "Administrator-managed customer accounts. Requires administrator authentication.")
public class AdminCustomerController {

    private final CustomerAccountService customerAccountService;

    public AdminCustomerController(CustomerAccountService customerAccountService) {
        this.customerAccountService = customerAccountService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a customer account",
            description = "Creates the account with a generated temporary password. The password is returned in this "
                    + "response only, is never stored in plain text and cannot be retrieved later. "
                    + "The customer must change it on first login.")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", ref = "#/components/responses/BadRequest")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", ref = "#/components/responses/Unauthorized")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", ref = "#/components/responses/Forbidden")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", ref = "#/components/responses/Conflict")
    public ApiResponse<CustomerCreationResponse> createCustomer(
            @Valid @RequestBody CreateCustomerRequest request,
            @RequestAttribute(AdminAccessInterceptor.ADMIN_ATTRIBUTE) AdminIdentity admin,
            HttpServletResponse response) {
        // The body contains a credential: forbid caches and proxies from keeping it.
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.PRAGMA, "no-cache");
        return ApiResponse.of(customerAccountService.createCustomerAccount(request, admin.id()));
    }
}
