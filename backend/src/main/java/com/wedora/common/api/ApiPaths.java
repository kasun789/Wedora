package com.wedora.common.api;

/**
 * Single source of truth for REST base paths. Controllers build their mappings from these constants,
 * e.g. {@code @RequestMapping(ApiPaths.V1 + "/customers")}. A breaking API change adds a new constant
 * (e.g. {@code V2}) while {@link #V1} keeps serving existing clients.
 */
public final class ApiPaths {

    /** Prefix shared by every versioned API; also used for CORS and OpenAPI rules. */
    public static final String BASE = "/api";

    /** Current API version. */
    public static final String V1 = BASE + "/v1";

    /** Administrator-only endpoints. Guarded by the admin access boundary (see AdminAccessInterceptor). */
    public static final String ADMIN = V1 + "/admin";

    private ApiPaths() {
    }
}
