package com.example.price.product;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class PriceValidatorTest {

    private final PriceValidator v = new PriceValidator(1, 100_000_000);

    private List<ValidationError> check(String price) {
        return v.validate(List.of(new PriceChange(0, "P1", price, "0")));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", value = {
            "NULL,REQUIRED", "'',REQUIRED", "-1,NOT_POSITIVE_INTEGER", "+5,NOT_POSITIVE_INTEGER",
            "1.0,NOT_POSITIVE_INTEGER", "' 10',NOT_POSITIVE_INTEGER", "1e3,NOT_POSITIVE_INTEGER", "'1,000',NOT_POSITIVE_INTEGER",
            "0,OUT_OF_RANGE", "100000001,OUT_OF_RANGE", "99999999999999999999,OUT_OF_RANGE"})
    void rejects(String price, String code) {
        assertThat(check(price)).extracting(ValidationError::code).containsExactly(code);
    }

    @ParameterizedTest
    @CsvSource({"1", "100000000", "0001500"})
    void accepts(String price) {
        assertThat(check(price)).isEmpty();
    }

    @Test
    void duplicateAndMissingFields() {
        List<ValidationError> e = v.validate(List.of(
                new PriceChange(0, "P1", "100", "0"),
                new PriceChange(1, "P1", "200", "0"),
                new PriceChange(2, "", "200", "0"),
                new PriceChange(3, "P3", "200", null)));
        assertThat(e).extracting(ValidationError::code)
                .containsExactly(ValidationError.DUPLICATE_ID, ValidationError.MISSING_ID, ValidationError.MISSING_VERSION);
    }

    @Test
    void faultInjectionIsInertWhenDisabled() {
        assertThatCode(() -> new FaultInjector(false).afterUpdate(1, 1)).doesNotThrowAnyException();
    }
}
