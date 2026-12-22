package com.gymmate.whitelabel.internal.application.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Brand colours on PUT /api/whitelabel/organisation and /gyms/{gymId}: null, empty, or hex. */
class WhitelabelSettingsRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"#abc", "abc", "#A1B2C3", "a1b2c3", "#000000"})
    void acceptsNullEmptyAndHexColours(String colour) {
        assertThat(validator.validate(withColours(colour, colour))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"red", "#12345", "#1234567", "#abcd", "#GGGGGG", " #abc", "#abc ", "rgb(0,0,0)", " "})
    void rejectsAnythingElse(String colour) {
        Set<ConstraintViolation<WhitelabelSettingsRequest>> primary = validator.validate(withColours(colour, null));
        Set<ConstraintViolation<WhitelabelSettingsRequest>> secondary = validator.validate(withColours(null, colour));

        assertThat(primary).extracting(v -> v.getPropertyPath().toString()).containsExactly("primaryColor");
        assertThat(secondary).extracting(v -> v.getPropertyPath().toString()).containsExactly("secondaryColor");
        assertThat(primary).extracting(ConstraintViolation::getMessage)
                .containsExactly("must be a hex colour such as #1A2B3C or #ABC");
    }

    private static WhitelabelSettingsRequest withColours(String primaryColor, String secondaryColor) {
        return new WhitelabelSettingsRequest(
                null, "Brand", null, null, primaryColor, secondaryColor, null, null, null, null, null,
                false, null, null, null, null, null, null, null,
                false, null, null, null, null, null,
                false, null, null, null, null, null);
    }
}
