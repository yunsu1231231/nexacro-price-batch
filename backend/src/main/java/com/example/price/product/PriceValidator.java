package com.example.price.product;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Server-side format validation (BR-08). Existence is checked against the DB by {@link PriceSaveService}.
 * Shared by every strategy so the comparison is fair.
 */
@Component
public class PriceValidator {

    private static final Pattern DIGITS = Pattern.compile("[0-9]+");

    private final long minPrice;
    private final long maxPrice;

    public PriceValidator(@Value("${price.min:1}") long minPrice,
                          @Value("${price.max:100000000}") long maxPrice) {
        this.minPrice = minPrice;
        this.maxPrice = maxPrice;
    }

    public long minPrice() { return minPrice; }
    public long maxPrice() { return maxPrice; }

    public List<ValidationError> validate(List<PriceChange> rows) {
        List<ValidationError> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (PriceChange r : rows) {
            String id = r.productId();
            if (id == null || id.isBlank()) {
                errors.add(new ValidationError(r.rowIndex(), id, ValidationError.MISSING_ID, "상품코드가 없습니다."));
                continue;
            }
            if (!seen.add(id)) {
                errors.add(new ValidationError(r.rowIndex(), id, ValidationError.DUPLICATE_ID, "중복된 상품코드입니다."));
            }
            if (r.rawVersion() == null || !DIGITS.matcher(r.rawVersion()).matches()) {
                errors.add(new ValidationError(r.rowIndex(), id, ValidationError.MISSING_VERSION, "버전 정보가 없습니다. 재조회 후 수정하세요."));
            }
            validatePrice(r, errors);
        }
        return errors;
    }

    private void validatePrice(PriceChange r, List<ValidationError> errors) {
        String p = r.rawPrice();
        if (p == null || p.isEmpty()) {
            errors.add(new ValidationError(r.rowIndex(), r.productId(), ValidationError.REQUIRED, "가격은 필수입니다."));
            return;
        }
        if (!DIGITS.matcher(p).matches()) {
            errors.add(new ValidationError(r.rowIndex(), r.productId(), ValidationError.NOT_POSITIVE_INTEGER, "가격은 양의 정수여야 합니다."));
            return;
        }
        String digits = p.replaceFirst("^0+(?=.)", "");
        if (digits.length() > 12 || Long.parseLong(digits) < minPrice || Long.parseLong(digits) > maxPrice) {
            errors.add(new ValidationError(r.rowIndex(), r.productId(), ValidationError.OUT_OF_RANGE,
                    "가격은 " + minPrice + " ~ " + maxPrice + " 사이여야 합니다."));
        }
    }

    /** Call only after {@link #validate} returned no errors. */
    public static long priceOf(PriceChange r) { return Long.parseLong(r.rawPrice()); }

    public static int versionOf(PriceChange r) { return Integer.parseInt(r.rawVersion()); }
}
