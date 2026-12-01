package com.example.price.web;

import com.example.price.nexacro.NxData;
import com.example.price.nexacro.NxDataset;
import com.example.price.nexacro.NxRow;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Development/benchmark-only helpers. Not registered in the default profile (SPEC §3: test functions are
 * separated from the normal runtime).
 */
@RestController
@RequestMapping("/api/dev")
@Profile({"dev", "test", "bench"})
public class DevController {

    private final JdbcTemplate jdbc;
    private final NexacroIo io;
    private final String screenCsv;

    public DevController(JdbcTemplate jdbc, NexacroIo io,
                         @Value("${price.bench.screen-csv:../benchmark/results/raw-results-screen.csv}") String screenCsv) {
        this.jdbc = jdbc;
        this.io = io;
        this.screenCsv = screenCsv;
    }

    /** Restores the deterministic initial state with n products. */
    @PostMapping("/reset")
    public void reset(HttpServletRequest req, HttpServletResponse res) throws IOException {
        NexacroIo.Incoming in = io.read(req);
        String n = in.param(req, "n");
        int count = n == null || n.isBlank() ? 1000 : Integer.parseInt(n);
        if (count < 1 || count > 100_000) throw new IllegalArgumentException("n out of range");
        jdbc.update("CALL seed_products(?)", count);
        io.write(res, new NxData().param(NxData.ERROR_CODE, 0).param(NxData.ERROR_MSG, "reset " + count));
    }

    /** Columns written for screen measurements; same names as the server benchmark CSV where meaning is equal. */
    static final List<String> SCREEN_COLUMNS = List.of("run_id", "scenario", "loaded_rows", "modified_rows", "strategy",
            "phase", "iteration", "order_in_round", "success", "error", "http_requests", "records_sent",
            "body_bytes_server", "total_ms", "server_ms_sum", "sql_select", "sql_update", "sql_insert", "updated_rows");

    /**
     * Appends the screen's measurement rows (ds_measure) to the raw screen CSV, unchanged. The values are produced
     * by the Nexacro runtime (timing = first save request start to final callback), never by the server.
     */
    @PostMapping("/measurements")
    public void measurements(HttpServletRequest req, HttpServletResponse res) throws IOException {
        NexacroIo.Incoming in = io.read(req);
        NxDataset ds = in.data().dataset("input");
        Path path = Path.of(screenCsv).toAbsolutePath().normalize();
        Files.createDirectories(path.getParent());
        boolean header = !Files.exists(path);
        StringBuilder sb = new StringBuilder();
        if (header) sb.append(String.join(",", SCREEN_COLUMNS)).append("\n");
        int n = 0;
        for (NxRow row : ds == null ? List.<NxRow>of() : ds.rows()) {
            List<String> cells = new ArrayList<>();
            for (String c : SCREEN_COLUMNS) cells.add(csv(row.get(c)));
            sb.append(String.join(",", cells)).append("\n");
            n++;
        }
        Files.writeString(path, sb.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        io.write(res, new NxData().param(NxData.ERROR_CODE, 0).param(NxData.ERROR_MSG, n + " rows -> " + path));
    }

    private static String csv(String v) {
        if (v == null) return "";
        if (v.contains(",") || v.contains("\"") || v.contains("\n")) return "\"" + v.replace("\"", "\"\"") + "\"";
        return v;
    }

    /**
     * Fast restore to the seed state without reseeding: every save bumps version, so rows with version &lt;&gt; 0
     * are exactly the touched rows. The price formula must match seed_products() in database/schema.sql.
     */
    @PostMapping("/restore")
    public void restore(HttpServletRequest req, HttpServletResponse res) throws IOException {
        io.read(req);
        int restored = jdbc.update("""
                UPDATE product
                   SET price = 1000 + ((CAST(SUBSTRING(product_id, 2) AS UNSIGNED) * 7919) % 99000) DIV 10 * 10,
                       version = 0, updated_at = '2026-01-01 00:00:00.000'
                 WHERE version <> 0""");
        jdbc.update("DELETE FROM save_request");
        io.write(res, new NxData().param(NxData.ERROR_CODE, 0).param(NxData.ERROR_MSG, "restored " + restored)
                .param("restored", restored));
    }
}
