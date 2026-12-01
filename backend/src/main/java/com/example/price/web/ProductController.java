package com.example.price.web;

import com.example.price.nexacro.NxColumn;
import com.example.price.nexacro.NxData;
import com.example.price.nexacro.NxDataset;
import com.example.price.nexacro.NxRow;
import com.example.price.nexacro.PlatformXmlException;
import com.example.price.nexacro.RowType;
import com.example.price.product.FaultInjector;
import com.example.price.product.PriceChange;
import com.example.price.product.PriceSaveService;
import com.example.price.product.Product;
import com.example.price.product.ProductMapper;
import com.example.price.product.SaveCommand;
import com.example.price.product.SaveRejectedException;
import com.example.price.product.SaveRequestRecord;
import com.example.price.product.SaveResult;
import com.example.price.product.Strategy;
import com.example.price.product.ValidationError;
import com.example.price.support.SqlStats;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Nexacro transaction endpoints. Request/response contract: docs/API.md.
 *
 * <p>ErrorCode follows Nexacro semantics: {@code >= 0} success (Nexacro then commits the input Dataset's
 * row states), {@code < 0} failure (row states are kept, BR-05). {@code txState} tells the client whether
 * the server is SURE nothing was committed.</p>
 */
@RestController
@RequestMapping("/api/products")
public class ProductController {

    private static final Logger log = LoggerFactory.getLogger(ProductController.class);

    // App codes live in -1xx so they cannot be confused with the runtime's own communication error codes.
    public static final int ERR_VALIDATION = -101;
    public static final int ERR_CONFLICT = -102;
    public static final int ERR_INJECTED = -103;
    public static final int ERR_KEY_REUSED = -104;
    public static final int ERR_BAD_REQUEST = -109;
    public static final int ERR_UNEXPECTED = -199;

    private final ProductMapper mapper;
    private final PriceSaveService saveService;
    private final FaultInjector faults;
    private final NexacroIo io;

    public ProductController(ProductMapper mapper, PriceSaveService saveService, FaultInjector faults, NexacroIo io) {
        this.mapper = mapper;
        this.saveService = saveService;
        this.faults = faults;
        this.io = io;
    }

    // ---------------------------------------------------------------- search (BR-01)

    @PostMapping("/search")
    public void search(HttpServletRequest req, HttpServletResponse res) throws IOException {
        long t0 = System.nanoTime();
        SqlStats.reset();
        NexacroIo.Incoming in;
        try {
            in = io.read(req);
        } catch (PlatformXmlException e) {
            io.write(res, error(ERR_BAD_REQUEST, "요청 형식 오류: " + e.getMessage(), "NOT_STARTED"));
            return;
        }
        String limit = in.param(req, "limit");
        List<Product> products = mapper.search(in.param(req, "productName"), in.param(req, "category"),
                limit == null || limit.isBlank() ? 0 : Integer.parseInt(limit));

        NxDataset ds = productColumns(new NxDataset("ds_product"));
        for (Product p : products) {
            Map<String, String> v = new LinkedHashMap<>();
            v.put("productId", p.productId());
            v.put("productName", p.productName());
            v.put("category", p.category());
            v.put("orgPrice", Long.toString(p.price()));
            v.put("price", Long.toString(p.price()));
            v.put("version", Integer.toString(p.version()));
            ds.row(NxRow.normal(v));
        }
        NxData out = ok("조회 " + products.size() + "건").param("rowCount", products.size()).dataset(ds);
        metrics(out, in.bodyBytes(), t0);
        io.write(res, out);
    }

    /** Column layout of ds_product. orgPrice = price at load time (display only); price = editable. */
    static NxDataset productColumns(NxDataset ds) {
        return ds.column(NxColumn.string("productId", 20))
                .column(NxColumn.string("productName", 100))
                .column(NxColumn.string("category", 30))
                .column(NxColumn.bigdecimal("orgPrice"))
                .column(NxColumn.bigdecimal("price"))
                .column(NxColumn.integer("version"));
    }

    // ---------------------------------------------------------------- save (BR-03, BR-04, §4.1)

    /** Baseline A: exactly one row per request, its own transaction. */
    @PostMapping("/save/single")
    public void saveSingle(HttpServletRequest req, HttpServletResponse res) throws IOException {
        save(Strategy.SINGLE, req, res);
    }

    /** Baseline B: all loaded rows, server identifies the changes. */
    @PostMapping("/save/all")
    public void saveAll(HttpServletRequest req, HttpServletResponse res) throws IOException {
        save(Strategy.ALL, req, res);
    }

    /** Improved: only rows Nexacro marked as updated (strInDatasets "input=ds_product:U"). */
    @PostMapping("/save/changed")
    public void saveChanged(HttpServletRequest req, HttpServletResponse res) throws IOException {
        save(Strategy.CHANGED, req, res);
    }

    private void save(Strategy strategy, HttpServletRequest req, HttpServletResponse res) throws IOException {
        long t0 = System.nanoTime();
        SqlStats.reset();
        NexacroIo.Incoming in;
        List<PriceChange> rows;
        String requestId;
        Integer failAt = null;
        int seq;
        try {
            in = io.read(req);
            rows = toChanges(in.data().dataset("input"));
            if (strategy == Strategy.SINGLE && rows.size() != 1) {
                throw new PlatformXmlException("save/single expects exactly 1 row but got " + rows.size());
            }
            requestId = blankToNull(in.param(req, "requestId"));
            seq = parseIntOr(in.param(req, "seq"), 0);
            if (faults.enabled()) failAt = parseIntOrNull(in.param(req, "failAt"));
        } catch (PlatformXmlException | IllegalArgumentException e) {
            io.write(res, error(ERR_BAD_REQUEST, "요청 형식 오류: " + e.getMessage(), "NOT_STARTED"));
            return;
        }

        NxData out;
        try {
            SaveResult r = saveService.save(new SaveCommand(strategy, requestId, rows, failAt, seq));
            String msg = switch (r.outcome()) {
                case APPLIED -> r.updated() + "건 저장 완료";
                case NO_CHANGE -> "변경된 상품이 없습니다";
                case ALREADY_APPLIED -> "이미 반영된 요청입니다 (" + r.changed() + "건)";
            };
            String txState = r.outcome() == SaveResult.Outcome.APPLIED ? "COMMITTED" : "NOTHING_TO_COMMIT";
            out = ok(msg)
                    .param("txState", txState)
                    .param("outcome", r.outcome())
                    .param("received", r.received())
                    .param("changed", r.changed())
                    .param("updated", r.updated())
                    .param("skipped", r.skipped());
            Map<String, String> res0 = new LinkedHashMap<>();
            res0.put("txState", txState);
            res0.put("outcome", r.outcome().name());
            res0.put("received", Integer.toString(r.received()));
            res0.put("changed", Integer.toString(r.changed()));
            res0.put("updated", Integer.toString(r.updated()));
            res0.put("skipped", Integer.toString(r.skipped()));
            out.dataset(single("ds_result", res0));

            if (faults.enabled() && "true".equals(in.param(req, "dropResponse"))) {
                // Simulates "committed, but the response never reached the client" (T10).
                log.warn("[fault] dropping response after commit, requestId={}", requestId);
                res.setStatus(502);
                res.setContentLength(0);
                return;
            }
        } catch (SaveRejectedException e) {
            if (e.kind() == SaveRejectedException.Kind.KEY_REUSED) {
                out = error(ERR_KEY_REUSED, e.errors().get(0).message(), "NOT_STARTED");
            } else {
                int code = e.kind() == SaveRejectedException.Kind.CONFLICT ? ERR_CONFLICT : ERR_VALIDATION;
                out = error(code, summarize(e), "ROLLED_BACK").dataset(errorDataset(e.errors()));
            }
        } catch (FaultInjector.InjectedFaultException e) {
            out = error(ERR_INJECTED, "[강제 실패] " + e.getMessage() + " — 전체 롤백됨", "ROLLED_BACK");
        } catch (RuntimeException e) {
            // Could have failed during commit: the server cannot promise a rollback.
            log.error("unexpected save failure, requestId={}", requestId, e);
            out = error(ERR_UNEXPECTED, "서버 오류: 저장 반영 여부를 확인하세요", "UNKNOWN");
        }
        out.param("strategy", strategy);
        metrics(out, in.bodyBytes(), t0);
        NxDataset result = out.dataset("ds_result");
        if (result != null) { // copy metrics into the dataset so the screen can record them
            Map<String, String> v = new LinkedHashMap<>(result.rows().get(0).values());
            for (String k : List.of("requestBytes", "sqlSelect", "sqlUpdate", "sqlInsert", "serverMicros")) v.put(k, out.param(k));
            out.dataset(single("ds_result", v));
        }
        io.write(res, out);
    }

    // ---------------------------------------------------------------- status (T10)

    @PostMapping("/save/status")
    public void status(HttpServletRequest req, HttpServletResponse res) throws IOException {
        long t0 = System.nanoTime();
        SqlStats.reset();
        NexacroIo.Incoming in = io.read(req);
        String requestId = blankToNull(in.param(req, "requestId"));
        if (requestId == null) {
            io.write(res, error(ERR_BAD_REQUEST, "requestId가 필요합니다", "NOT_STARTED"));
            return;
        }
        SaveRequestRecord rec = saveService.status(requestId);
        String state = rec == null ? "NOT_FOUND" : "COMMITTED";
        String updated = Integer.toString(rec == null ? 0 : rec.updatedRows());
        Map<String, String> v = new LinkedHashMap<>();
        v.put("requestId", requestId);
        v.put("requestState", state);
        v.put("updated", updated);
        NxData out = ok(rec == null ? "반영되지 않음" : "반영됨 (" + rec.updatedRows() + "건)")
                .param("requestId", requestId)
                .param("requestState", state)
                .param("updated", updated)
                .dataset(single("ds_status", v));
        metrics(out, in.bodyBytes(), t0);
        io.write(res, out);
    }

    // ---------------------------------------------------------------- helpers

    static List<PriceChange> toChanges(NxDataset ds) {
        if (ds == null) throw new PlatformXmlException("Dataset 'input' is missing");
        List<PriceChange> list = new ArrayList<>(ds.rows().size());
        int i = 0;
        for (NxRow row : ds.rows()) {
            if (row.type() == RowType.INSERT || row.type() == RowType.DELETE) {
                throw new PlatformXmlException("row " + i + ": insert/delete is not allowed in price change");
            }
            list.add(new PriceChange(i++, row.get("productId"), row.get("price"), row.get("version")));
        }
        return list;
    }

    private static NxDataset errorDataset(List<ValidationError> errors) {
        NxDataset ds = new NxDataset("ds_error")
                .column(NxColumn.integer("rowIndex"))
                .column(NxColumn.string("productId", 20))
                .column(NxColumn.string("code", 30))
                .column(NxColumn.string("message", 200));
        for (ValidationError e : errors) {
            Map<String, String> v = new LinkedHashMap<>();
            v.put("rowIndex", Integer.toString(e.rowIndex()));
            v.put("productId", e.productId());
            v.put("code", e.code());
            v.put("message", e.message());
            ds.row(NxRow.normal(v));
        }
        return ds;
    }

    /** ErrorMsg must stand on its own: on failure the client may not receive out-datasets. */
    private static String summarize(SaveRejectedException e) {
        StringBuilder sb = new StringBuilder(e.kind() == SaveRejectedException.Kind.CONFLICT ? "[충돌] " : "[검증 실패] ");
        sb.append(e.errors().size()).append("건 — 전체 저장 취소");
        e.errors().stream().limit(5).forEach(err ->
                sb.append("\n").append(err.productId()).append(": ").append(err.message()).append(" (").append(err.code()).append(")"));
        if (e.errors().size() > 5) sb.append("\n... 외 ").append(e.errors().size() - 5).append("건");
        return sb.toString();
    }

    private static NxData ok(String msg) {
        return new NxData().param(NxData.ERROR_CODE, 0).param(NxData.ERROR_MSG, msg);
    }

    /**
     * On failure the client may not receive Parameters/Datasets, so the transaction state is also embedded in
     * ErrorMsg as a machine-readable prefix: {@code TX=<state>|<human message>}. No prefix => client assumes UNKNOWN.
     */
    private static NxData error(int code, String msg, String txState) {
        return new NxData().param(NxData.ERROR_CODE, code).param(NxData.ERROR_MSG, "TX=" + txState + "|" + msg)
                .param("txState", txState);
    }

    private static NxDataset single(String id, Map<String, String> values) {
        NxDataset ds = new NxDataset(id);
        values.keySet().forEach(k -> ds.column(NxColumn.string(k, 50)));
        ds.row(NxRow.normal(values));
        return ds;
    }

    private static void metrics(NxData out, int requestBytes, long t0) {
        out.param("requestBytes", requestBytes)
                .param("sqlSelect", SqlStats.selects())
                .param("sqlUpdate", SqlStats.updates())
                .param("sqlInsert", SqlStats.inserts())
                .param("serverMicros", (System.nanoTime() - t0) / 1000);
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s; }

    private static int parseIntOr(String s, int dflt) {
        Integer v = parseIntOrNull(s);
        return v == null ? dflt : v;
    }

    private static Integer parseIntOrNull(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not an integer: " + s);
        }
    }
}
