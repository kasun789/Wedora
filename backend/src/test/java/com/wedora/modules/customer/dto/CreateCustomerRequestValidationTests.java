package com.wedora.modules.customer.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class CreateCustomerRequestValidationTests {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeFactory() {
        factory.close();
    }

    private static Set<ConstraintViolation<CreateCustomerRequest>> validate(String name, String email, String phone) {
        return validator.validate(new CreateCustomerRequest(name, email, phone));
    }

    private static List<String> invalidFields(Set<ConstraintViolation<CreateCustomerRequest>> violations) {
        return violations.stream().map(v -> v.getPropertyPath().toString()).distinct().toList();
    }

    @Test
    void acceptsValidRequests() {
        assertThat(validate("Sample Customer", "customer@example.com", "+94771234567")).isEmpty();
        assertThat(validate("Sample Customer", "Customer.Name+tag@Example.co.lk", "0771234567")).isEmpty();
        assertThat(validate("Sample Customer", "customer@example.com", "+14155552671")).isEmpty();
    }

    @Test
    void rejectsMissingOrBlankFullName() {
        assertThat(invalidFields(validate(null, "customer@example.com", "+94771234567"))).containsExactly("fullName");
        assertThat(invalidFields(validate("   ", "customer@example.com", "+94771234567"))).containsExactly("fullName");
    }

    @Test
    void rejectsTooLongFullName() {
        assertThat(invalidFields(validate("x".repeat(101), "customer@example.com", "+94771234567"))).containsExactly("fullName");
        assertThat(validate("x".repeat(100), "customer@example.com", "+94771234567")).isEmpty();
    }

    @Test
    void rejectsInvalidEmails() {
        for (String email : new String[] {null, "", "not-an-email", "a@b", "@example.com", "a b@example.com", "a@@example.com"}) {
            assertThat(invalidFields(validate("Sample", email, "+94771234567")))
                    .as("email '%s'", email).containsExactly("email");
        }
    }

    @Test
    void rejectsTooLongEmail() {
        String email = "a".repeat(250) + "@b.co";
        assertThat(invalidFields(validate("Sample", email, "+94771234567"))).contains("email");
    }

    @Test
    void rejectsInvalidPhoneNumbers() {
        for (String phone : new String[] {null, "", "12345", "+0123456789", "077123456", "07712345678", "abc", "+94 77 123 4567", "+947712"}) {
            assertThat(invalidFields(validate("Sample", "customer@example.com", phone)))
                    .as("phone '%s'", phone).containsExactly("phoneNumber");
        }
    }
}
