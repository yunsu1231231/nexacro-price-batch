package com.example.price.web;

import com.example.price.nexacro.NxData;
import com.example.price.nexacro.NxDataset;
import com.example.price.nexacro.NxRow;
import com.example.price.nexacro.RowType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Server-side verification of SPEC §7 against the real MySQL instance (port 3307, see database/localdb.sh).
 * DB state is always read through a separate JdbcTemplate connection, i.e. a different transaction from the save.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SaveStrategyIntegrationTest {

    static final int N = 100;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    Map<String, long[]> initial; // id -> {price, version}

    @BeforeEach
    void resetDb() {
        jdbc.update("CALL seed_products(?)", N);
        initial = snapshot();
    }

    Map<String, long[]> snapshot() {
        Map<String, long[]> m = new LinkedHashMap<>();
        jdbc.query("SELECT product_id, price, version FROM product ORDER BY product_id",
                rs -> { m.put(rs.getString(1), new long[]{rs.getLong(2), rs.getLong(3)}); });
        return m;
    }

    static String id(int i) { return String.format("P%06d", i); }

    long price(String id) { return initial.get(id)[0]; }

    /** Target price for the i-th test change: deterministic and always different from the current price. */
    long newPrice(String id) { return price(id) + 10; }

    NxData call(String path, NxDataset ds, Map<String, String> params) throws Exception {
        MvcResult r = mvc.perform(MockMvcRequestBuilders.post(path).contentType("text/xml").content(NxRequests.body(ds, params))).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return NxRequests.parse(r.getResponse().getContentAsByteArray());
    }

    /** Ids whose DB row differs from the initial snapshot. */
    List<String> changedIds() {
        Map<String, long[]> now = snapshot();
        return now.keySet().stream().filter(k -> now.get(k)[0] != initial.get(k)[0] || now.get(k)[1] != initial.get(k)[1]).toList();
    }

    NxDataset changedRows(int from, int toInclusive) {
        NxDataset ds = NxRequests.input();
        for (int i = from; i <= toInclusive; i++) {
            String id = id(i);
            ds.row(NxRequests.row(RowType.UPDATE, id, price(id), Long.toString(newPrice(id)), 0));
        }
        return ds;
    }

    /** All N rows as Baseline B sends them; rows in [from,to] modified. */
    NxDataset allRows(int from, int toInclusive) {
        NxDataset ds = NxRequests.input();
        for (int i = 1; i <= N; i++) {
            String id = id(i);
            boolean mod = i >= from && i <= toInclusive;
            ds.row(NxRequests.row(mod ? RowType.UPDATE : RowType.NORMAL, id, price(id),
                    Long.toString(mod ? newPrice(id) : price(id)), 0));
        }
        return ds;
    }

    // ------------------------------------------------------------------ T01

    @Test
    @DisplayName("T01 Improved: 10 changed rows applied, nothing else touched, 10 UPDATEs")
    void t01_improved() throws Exception {
        NxData r = call("/api/products/save/changed", changedRows(11, 20), Map.of("requestId", "t01-imp"));
        assertThat(r.param("ErrorCode")).isEqualTo("0");
        assertThat(r.param("updated")).isEqualTo("10");
        assertThat(r.param("sqlUpdate")).isEqualTo("10");
        assertThat(r.param("sqlSelect")).as("idempotency lookup + findByIds").isEqualTo("2");
        assertThat(r.param("sqlInsert")).isEqualTo("1");
        NxRow res = r.dataset("ds_result").rows().get(0);
        assertThat(res.get("updated")).isEqualTo("10");
        assertThat(res.get("txState")).isEqualTo("COMMITTED");
        assertThat(Integer.parseInt(res.get("requestBytes"))).isPositive();
        assertThat(changedIds()).containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(11, 20).mapToObj(SaveStrategyIntegrationTest::id).toList());
        assertThat(jdbc.queryForObject("SELECT price FROM product WHERE product_id=?", Long.class, id(11))).isEqualTo(newPrice(id(11)));
    }

    @Test
    @DisplayName("T01 Baseline B: all 100 rows sent, server identifies the 10 changes")
    void t01_all() throws Exception {
        NxData r = call("/api/products/save/all", allRows(11, 20), Map.of("requestId", "t01-all"));
        assertThat(r.param("ErrorCode")).isEqualTo("0");
        assertThat(r.param("received")).isEqualTo("100");
        assertThat(r.param("changed")).isEqualTo("10");
        assertThat(r.param("skipped")).isEqualTo("90");
        assertThat(r.param("sqlUpdate")).isEqualTo("10");
        assertThat(changedIds()).hasSize(10);
    }

    @Test
    @DisplayName("T01 Baseline A: one request per row, each commits")
    void t01_single() throws Exception {
        for (int i = 11; i <= 20; i++) {
            NxDataset ds = changedRows(i, i);
            NxData r = call("/api/products/save/single", ds, Map.of("requestId", "t01-s-" + i, "seq", Integer.toString(i - 11)));
            assertThat(r.param("ErrorCode")).isEqualTo("0");
        }
        assertThat(changedIds()).hasSize(10);
    }

    // ------------------------------------------------------------------ T02

    @Test
    @DisplayName("T02 rows restored to original price produce no UPDATE")
    void t02_restored() throws Exception {
        NxDataset ds = NxRequests.input();
        ds.row(NxRequests.row(RowType.UPDATE, id(1), price(id(1)), Long.toString(price(id(1))), 0));
        NxData r = call("/api/products/save/changed", ds, Map.of());
        assertThat(r.param("ErrorCode")).isEqualTo("0");
        assertThat(r.param("outcome")).isEqualTo("NO_CHANGE");
        assertThat(r.param("sqlUpdate")).isEqualTo("0");

        NxData b = call("/api/products/save/all", allRows(0, -1), Map.of());
        assertThat(b.param("outcome")).isEqualTo("NO_CHANGE");
        assertThat(b.param("sqlUpdate")).isEqualTo("0");
        assertThat(changedIds()).isEmpty();
    }

    // ------------------------------------------------------------------ T03

    @Test
    @DisplayName("T03 invalid values are rejected by the server and nothing is applied")
    void t03_validation() throws Exception {
        String[][] cases = {
                {"", "REQUIRED"}, {"-100", "NOT_POSITIVE_INTEGER"}, {"12.5", "NOT_POSITIVE_INTEGER"},
                {"abc", "NOT_POSITIVE_INTEGER"}, {"0", "OUT_OF_RANGE"}, {"100000001", "OUT_OF_RANGE"},
                {"9999999999999", "OUT_OF_RANGE"}, {null, "REQUIRED"}
        };
        for (String[] c : cases) {
            NxDataset ds = changedRows(1, 3);
            ds.row(NxRequests.row(RowType.UPDATE, id(4), price(id(4)), c[0], 0));
            NxData r = call("/api/products/save/changed", ds, Map.of());
            assertThat(r.param("ErrorCode")).as("case %s", c[0]).isEqualTo("-101");
            assertThat(r.param("txState")).isEqualTo("ROLLED_BACK");
            assertThat(r.param("ErrorMsg")).contains(c[1]);
            assertThat(r.dataset("ds_error").rows()).extracting(x -> x.get("code")).contains(c[1]);
        }
        assertThat(changedIds()).isEmpty();
    }

    @Test
    @DisplayName("T03 duplicate id and unknown product are rejected without partial apply")
    void t03_duplicateAndMissing() throws Exception {
        NxDataset dup = changedRows(1, 3);
        dup.row(NxRequests.row(RowType.UPDATE, id(2), price(id(2)), "5000", 0));
        assertThat(call("/api/products/save/changed", dup, Map.of()).param("ErrorMsg")).contains("DUPLICATE_ID");

        NxDataset missing = changedRows(1, 3);
        missing.row(NxRequests.row(RowType.UPDATE, "NOPE01", 1000, "5000", 0));
        NxData r = call("/api/products/save/changed", missing, Map.of());
        assertThat(r.param("ErrorCode")).isEqualTo("-101");
        assertThat(r.param("ErrorMsg")).contains("NOT_FOUND");
        assertThat(changedIds()).isEmpty();
    }

    @Test
    @DisplayName("insert/delete rows are refused (price change only)")
    void insertRowRefused() throws Exception {
        NxDataset ds = NxRequests.input();
        ds.row(NxRequests.row(RowType.INSERT, "NEW001", 1000, "1000", 0));
        assertThat(call("/api/products/save/changed", ds, Map.of()).param("ErrorCode")).isEqualTo("-109");
    }

    // ------------------------------------------------------------------ T04 (experiment)

    @Test
    @DisplayName("T04 Baseline A: failure at the 5th save leaves 4 products changed (partial apply reproduced)")
    void t04_single_partial() throws Exception {
        int ok = 0;
        for (int i = 1; i <= 10; i++) {
            NxData r = call("/api/products/save/single", changedRows(i, i),
                    Map.of("requestId", "t04-s-" + i, "seq", Integer.toString(i - 1), "failAt", "5"));
            if (!"0".equals(r.param("ErrorCode"))) {
                assertThat(r.param("ErrorCode")).isEqualTo("-103");
                break; // Baseline A stops at the first failure
            }
            ok++;
        }
        assertThat(ok).isEqualTo(4);
        assertThat(changedIds()).containsExactly(id(1), id(2), id(3), id(4));
    }

    @Test
    @DisplayName("T04 Improved: failure after the 5th UPDATE rolls back all 5 executed updates")
    void t04_changed_rollback() throws Exception {
        NxData r = call("/api/products/save/changed", changedRows(1, 10), Map.of("requestId", "t04-c", "failAt", "5"));
        assertThat(r.param("ErrorCode")).isEqualTo("-103");
        assertThat(r.param("txState")).isEqualTo("ROLLED_BACK");
        assertThat(r.param("sqlUpdate")).as("updates really executed before the fault").isEqualTo("5");
        assertThat(r.param("ErrorMsg")).startsWith("TX=ROLLED_BACK|");
        assertThat(changedIds()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM save_request WHERE request_id='t04-c'", Integer.class)).isZero();

        // retry without fault succeeds with the same key (nothing was committed under it)
        NxData retry = call("/api/products/save/changed", changedRows(1, 10), Map.of("requestId", "t04-c"));
        assertThat(retry.param("ErrorCode")).isEqualTo("0");
        assertThat(changedIds()).hasSize(10);
    }

    @Test
    @DisplayName("T04 Baseline B: same fault rolls back the whole batch")
    void t04_all_rollback() throws Exception {
        NxData r = call("/api/products/save/all", allRows(1, 10), Map.of("failAt", "5"));
        assertThat(r.param("ErrorCode")).isEqualTo("-103");
        assertThat(changedIds()).isEmpty();
    }

    // ------------------------------------------------------------------ T10 (server part)

    @Test
    @DisplayName("T10 committed but response lost: status says COMMITTED, retry with same key is not re-applied")
    void t10_lostResponse() throws Exception {
        byte[] body = NxRequests.body(changedRows(1, 3), Map.of("requestId", "t10", "dropResponse", "true"));
        MvcResult lost = mvc.perform(MockMvcRequestBuilders.post("/api/products/save/changed").contentType("text/xml").content(body)).andReturn();
        assertThat(lost.getResponse().getStatus()).isEqualTo(502);
        assertThat(lost.getResponse().getContentLength()).isZero();
        Map<String, long[]> afterCommit = snapshot();
        assertThat(changedIds()).hasSize(3);

        NxData st = call("/api/products/save/status", null, Map.of("requestId", "t10"));
        assertThat(st.param("requestState")).isEqualTo("COMMITTED");
        assertThat(st.param("updated")).isEqualTo("3");
        assertThat(st.dataset("ds_status").rows().get(0).get("requestState")).isEqualTo("COMMITTED");

        NxData replay = call("/api/products/save/changed", changedRows(1, 3), Map.of("requestId", "t10"));
        assertThat(replay.param("ErrorCode")).isEqualTo("0");
        assertThat(replay.param("outcome")).isEqualTo("ALREADY_APPLIED");
        assertThat(replay.param("sqlUpdate")).isEqualTo("0");
        Map<String, long[]> afterReplay = snapshot();
        afterCommit.forEach((k, v) -> assertThat(afterReplay.get(k)).as(k).containsExactly(v[0], v[1]));

        NxData unknown = call("/api/products/save/status", null, Map.of("requestId", "never-sent"));
        assertThat(unknown.param("requestState")).isEqualTo("NOT_FOUND");
    }

    @Test
    @DisplayName("T10 key reused with different content after a commit is refused (-104), not reported as applied")
    void t10_keyReusedWithDifferentContent() throws Exception {
        assertThat(call("/api/products/save/changed", changedRows(1, 3), Map.of("requestId", "k1")).param("ErrorCode")).isEqualTo("0");
        Map<String, long[]> afterFirst = snapshot();

        // client lost the response, user edited one more row, and resent under the same key
        NxData r = call("/api/products/save/changed", changedRows(1, 4), Map.of("requestId", "k1"));
        assertThat(r.param("ErrorCode")).isEqualTo("-104");
        assertThat(r.param("ErrorMsg")).startsWith("TX=NOT_STARTED|");
        Map<String, long[]> now = snapshot();
        afterFirst.forEach((k, v) -> assertThat(now.get(k)).as(k).containsExactly(v[0], v[1]));

        // same content under the same key is still an idempotent replay, independent of row order
        NxDataset reversed = NxRequests.input();
        for (int i = 3; i >= 1; i--) {
            String id = id(i);
            reversed.row(NxRequests.row(RowType.UPDATE, id, price(id), Long.toString(newPrice(id)), 0));
        }
        assertThat(call("/api/products/save/changed", reversed, Map.of("requestId", "k1")).param("outcome")).isEqualTo("ALREADY_APPLIED");
    }

    @Test
    @DisplayName("T05 server side: after a rolled-back failure the same key can carry corrected values")
    void t05_sameKeyAfterValidationFailure() throws Exception {
        NxDataset bad = changedRows(1, 2);
        bad.row(NxRequests.row(RowType.UPDATE, id(3), price(id(3)), "-5", 0));
        assertThat(call("/api/products/save/changed", bad, Map.of("requestId", "k2")).param("ErrorCode")).isEqualTo("-101");
        NxData fixed = call("/api/products/save/changed", changedRows(1, 3), Map.of("requestId", "k2"));
        assertThat(fixed.param("ErrorCode")).isEqualTo("0");
        assertThat(fixed.param("updated")).isEqualTo("3");
    }

    // ------------------------------------------------------------------ T11 (optional)

    @Test
    @DisplayName("T11 stale version: the second writer is rejected, first change preserved")
    void t11_conflict() throws Exception {
        // client 1 and client 2 both loaded version 0
        assertThat(call("/api/products/save/changed", changedRows(1, 1), Map.of()).param("ErrorCode")).isEqualTo("0");
        NxDataset stale = NxRequests.input();
        stale.row(NxRequests.row(RowType.UPDATE, id(1), price(id(1)), "77770", 0));
        NxData r = call("/api/products/save/changed", stale, Map.of());
        assertThat(r.param("ErrorCode")).isEqualTo("-102");
        assertThat(jdbc.queryForObject("SELECT price FROM product WHERE product_id=?", Long.class, id(1))).isEqualTo(newPrice(id(1)));
    }

    @Test
    @DisplayName("Finding: Baseline B treats a stale untouched row as an edit (Improved does not send it)")
    void b_staleUntouchedRow() throws Exception {
        // another user changes P000050 after our screen loaded
        jdbc.update("UPDATE product SET price = price + 500, version = version + 1 WHERE product_id = ?", id(50));

        NxData b = call("/api/products/save/all", allRows(1, 2), Map.of());
        assertThat(b.param("ErrorCode")).as("B rejects the whole batch because of a row the user never touched").isEqualTo("-102");
        assertThat(b.param("ErrorMsg")).contains(id(50));

        NxData imp = call("/api/products/save/changed", changedRows(1, 2), Map.of());
        assertThat(imp.param("ErrorCode")).isEqualTo("0");
    }

    @Test
    @DisplayName("dev restore returns every row to the exact seed state")
    void devRestoreMatchesSeed() throws Exception {
        call("/api/products/save/changed", changedRows(1, 30), Map.of("requestId", "restore-test"));
        assertThat(changedIds()).hasSize(30);
        NxData r = call("/api/dev/restore", null, Map.of());
        assertThat(r.param("restored")).isEqualTo("30");
        assertThat(changedIds()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM save_request", Integer.class)).isZero();
    }

    // ------------------------------------------------------------------ BR-01

    @Test
    @DisplayName("BR-01 search by name and category")
    void search() throws Exception {
        Map<String, String> p = new HashMap<>();
        p.put("productName", "우유");
        p.put("category", "가공식품");
        NxData r = call("/api/products/search", null, p);
        assertThat(r.param("ErrorCode")).isEqualTo("0");
        List<NxRow> rows = r.dataset("ds_product").rows();
        assertThat(rows).isNotEmpty().allSatisfy(x -> {
            assertThat(x.get("productName")).contains("우유");
            assertThat(x.get("category")).isEqualTo("가공식품");
            assertThat(x.get("orgPrice")).isEqualTo(x.get("price"));
        });
        int expected = jdbc.queryForObject("SELECT COUNT(*) FROM product WHERE product_name LIKE '%우유%' AND category='가공식품'", Integer.class);
        assertThat(rows).hasSize(expected);
    }
}
