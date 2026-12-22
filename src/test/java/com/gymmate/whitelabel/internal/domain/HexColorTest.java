package com.gymmate.whitelabel.internal.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class HexColorTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "#1a2b3c, #1A2B3C",
            "1a2b3c,  #1A2B3C",
            "#ABCDEF, #ABCDEF",
            "#abc,    #AABBCC",
            "abc,     #AABBCC",
            "'  #f05 ', #FF0055",
            "000,     #000000",
    })
    void normalisesToUppercaseSixDigitHex(String stored, String expected) {
        assertThat(HexColor.normalize(stored)).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "red", "#12345", "#1234567", "#ABCD", "#GGGGGG", "##abc", "rgb(0,0,0)",
            "#abc;", "0x123456", "#12 34 56"})
    void junkBecomesNull(String stored) {
        assertThat(HexColor.normalize(stored)).isNull();
    }

    @Test
    void validityMatchesWhatTheRequestAccepts() {
        assertThat(HexColor.isValid("#abc")).isTrue();
        assertThat(HexColor.isValid("ABC")).isTrue();
        assertThat(HexColor.isValid("#A1B2C3")).isTrue();
        assertThat(HexColor.isValid("a1b2c3")).isTrue();
        assertThat(HexColor.isValid(null)).isFalse();
        assertThat(HexColor.isValid("")).isFalse();
        assertThat(HexColor.isValid(" #abc")).isFalse();
        assertThat(HexColor.isValid("#abcd")).isFalse();
    }
}
