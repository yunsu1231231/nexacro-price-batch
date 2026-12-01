package com.example.price.product;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The single save path shared by all strategies (ADR-003). Strategies differ only in WHICH rows the client
 * sends and HOW MANY requests it makes; validation, change identification, UPDATE SQL and the transaction
 * boundary of one call are identical.
 *
 * <p>One call = one transaction (BR-04). Any exception rolls back every update of the call.</p>
 */
@Service
public class PriceSaveService {

    private final ProductMapper mapper;
    private final PriceValidator validator;
    private final FaultInjector faults;

    public PriceSaveService(ProductMapper mapper, PriceValidator validator, FaultInjector faults) {
        this.mapper = mapper;
        this.validator = validator;
        this.faults = faults;
    }

    @Transactional(rollbackFor = Exception.class)
    public SaveResult save(SaveCommand cmd) {
        List<PriceChange> rows = cmd.rows();
        String hash = payloadHash(rows);

        // 0. Idempotent replay: the batch with this key has already been committed.
        if (cmd.requestId() != null) {
            SaveRequestRecord prior = mapper.findSaveRequest(cmd.requestId());
            if (prior != null) return replay(prior, hash, rows.size());
        }

        // 1. Format validation (no DB access yet).
        List<ValidationError> errors = validator.validate(rows);
        if (!errors.isEmpty()) throw new SaveRejectedException(SaveRejectedException.Kind.VALIDATION, errors);
        if (rows.isEmpty()) return new SaveResult(SaveResult.Outcome.NO_CHANGE, 0, 0, 0);

        // 2. Existence check + current state.
        Set<String> ids = new LinkedHashSet<>();
        rows.forEach(r -> ids.add(r.productId()));
        Map<String, Product> current = new HashMap<>();
        for (Product p : mapper.findByIds(ids)) current.put(p.productId(), p);
        for (PriceChange r : rows) {
            if (!current.containsKey(r.productId())) {
                errors.add(new ValidationError(r.rowIndex(), r.productId(), ValidationError.NOT_FOUND, "존재하지 않는 상품입니다."));
            }
        }
        if (!errors.isEmpty()) throw new SaveRejectedException(SaveRejectedException.Kind.VALIDATION, errors);

        // 3. Change identification: a row is a change iff its price differs from the DB (same rule for all strategies).
        List<PriceChange> changed = new ArrayList<>();
        for (PriceChange r : rows) {
            if (PriceValidator.priceOf(r) != current.get(r.productId()).price()) changed.add(r);
        }
        if (changed.isEmpty()) return new SaveResult(SaveResult.Outcome.NO_CHANGE, rows.size(), 0, 0);

        // 4. Idempotency record first: holds the key lock for the rest of the transaction.
        if (cmd.requestId() != null) {
            try {
                mapper.insertSaveRequest(cmd.requestId(), cmd.strategy().name(), changed.size(), hash);
            } catch (DuplicateKeyException e) {
                // A concurrent request with the same key committed first.
                SaveRequestRecord prior = mapper.findSaveRequestLocked(cmd.requestId());
                if (prior == null) throw e;
                return replay(prior, hash, rows.size());
            }
        }

        // 5. Updates with optimistic version check.
        int updated = 0;
        int ordinal = cmd.ordinalOffset();
        List<ValidationError> conflicts = new ArrayList<>();
        for (PriceChange r : changed) {
            int n = mapper.updatePrice(r.productId(), PriceValidator.priceOf(r), PriceValidator.versionOf(r));
            ordinal++;
            if (n != 1) {
                conflicts.add(new ValidationError(r.rowIndex(), r.productId(), "CONFLICT",
                        "다른 사용자가 먼저 변경했습니다. 재조회 후 다시 수정하세요."));
            }
            updated += n;
            faults.afterUpdate(cmd.failAtUpdate(), ordinal);
        }
        if (!conflicts.isEmpty()) throw new SaveRejectedException(SaveRejectedException.Kind.CONFLICT, conflicts);

        return new SaveResult(SaveResult.Outcome.APPLIED, rows.size(), changed.size(), updated);
    }

    /**
     * Same key + same content = the earlier commit is the answer (no re-apply).
     * Same key + different content = the client's view is stale; refuse instead of claiming success (ADR-004).
     */
    private static SaveResult replay(SaveRequestRecord prior, String hash, int received) {
        if (!prior.payloadHash().equals(hash)) {
            throw new SaveRejectedException(SaveRejectedException.Kind.KEY_REUSED, List.of(new ValidationError(-1, null,
                    "KEY_REUSED", "같은 요청번호로 다른 내용이 이미 반영되었습니다. 재조회 후 다시 수정하세요.")));
        }
        return new SaveResult(SaveResult.Outcome.ALREADY_APPLIED, received, prior.updatedRows(), 0);
    }

    /** SHA-256 over (productId, price, version) sorted by productId: independent of row order. */
    static String payloadHash(List<PriceChange> rows) {
        List<String> lines = new ArrayList<>(rows.size());
        for (PriceChange r : rows) lines.add(String.join("|", r.productId(), String.valueOf(r.rawPrice()), String.valueOf(r.rawVersion())));
        Collections.sort(lines);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (String l : lines) {
                md.update(l.getBytes(StandardCharsets.UTF_8));
                md.update((byte) 10); // newline separator
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Answers "did batch X commit?" (T10). Waits for an in-flight transaction holding the key. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SaveRequestRecord status(String requestId) {
        return mapper.findSaveRequestLocked(requestId);
    }
}
