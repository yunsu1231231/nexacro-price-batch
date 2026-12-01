package com.example.price.web;

import com.example.price.nexacro.NxColumn;
import com.example.price.nexacro.NxData;
import com.example.price.nexacro.NxDataset;
import com.example.price.nexacro.NxRow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DevMeasurementsTest {

    @TempDir
    static Path dir;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("price.bench.screen-csv", () -> dir.resolve("screen.csv").toString());
    }

    @Autowired MockMvc mvc;

    @Test
    void appendsScreenRowsVerbatimWithHeaderOnce() throws Exception {
        NxDataset ds = new NxDataset("input");
        DevController.SCREEN_COLUMNS.forEach(c -> ds.column(NxColumn.string(c, 50)));
        Map<String, String> v = new LinkedHashMap<>();
        v.put("run_id", "screen-1");
        v.put("scenario", "S1");
        v.put("strategy", "C_changed");
        v.put("total_ms", "12.5");
        v.put("error", "a,b \"quoted\"");
        ds.row(NxRow.normal(v));

        for (int i = 0; i < 2; i++) {
            mvc.perform(MockMvcRequestBuilders.post("/api/dev/measurements").contentType("text/xml")
                    .content(NxRequests.body(ds, Map.of()))).andReturn();
        }
        List<String> lines = Files.readAllLines(dir.resolve("screen.csv"), StandardCharsets.UTF_8);
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).startsWith("run_id,scenario,");
        assertThat(lines.get(1)).startsWith("screen-1,S1,").contains("\"a,b \"\"quoted\"\"\"").contains(",12.5,");
    }
}
