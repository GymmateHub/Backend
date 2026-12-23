package com.gymmate.shared.validation;

import com.gymmate.shared.security.InputSanitizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("@SafeHtml")
class SafeHtmlValidatorTest {

    private final SafeHtmlValidator validator = new SafeHtmlValidator();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(validator, "sanitizationService", new InputSanitizationService());
    }

    @ParameterizedTest(name = "accepts \"{0}\"")
    @DisplayName("accepts plain text, whatever its spacing")
    @ValueSource(strings = {
            "Gym Kink", "Café Fitness Zürich ", " Gym Kink", "Gym  Kink", "Gym\tKink", "Gym Kink\n",
            "Kemi's Gym & Spa", "نادي الرياض ", "   "})
    void acceptsText(String value) {
        assertThat(validator.isValid(value, null)).isTrue();
    }

    @ParameterizedTest(name = "refuses \"{0}\"")
    @DisplayName("refuses markup and script, with or without extra spaces")
    @ValueSource(strings = {
            "<b>Gym</b>", "Gym <script>alert(1)</script>", "javascript:alert(1)", "Gym onclick=x",
            " <i>Gym</i> ", "Gym  <br>  Kink"})
    void refusesMarkup(String value) {
        assertThat(validator.isValid(value, null)).isFalse();
    }
}
