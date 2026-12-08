package com.wedora.modules.customer.service;

import java.util.Locale;

/** The single definition of how e-mail addresses are normalised before they are stored or looked up. */
public final class EmailAddresses {

    private EmailAddresses() {
    }

    /** Trims and lower-cases with a locale-independent rule, so comparisons are case-insensitive. */
    public static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
