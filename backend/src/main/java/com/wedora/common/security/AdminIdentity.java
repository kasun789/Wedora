package com.wedora.common.security;

import java.util.UUID;

/** The authenticated administrator on whose behalf an admin request is processed. */
public record AdminIdentity(UUID id) {
}
