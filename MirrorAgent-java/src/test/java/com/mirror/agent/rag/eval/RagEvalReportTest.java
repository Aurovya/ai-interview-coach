package com.mirror.agent.rag.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.File;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RagEvalReportTest {

    @Test
    void latestOfflineReportKeepsExpectedRecall() throws Exception {
        JsonNode root = new ObjectMapper().readTree(
                new File("data/eval/reports/eval_report_20260614_151045.json"));
        JsonNode overall = root.path("overall");

        assertEquals(0.7833, overall.path("recall_at_10").asDouble(), 0.0001);
        assertEquals(0.8567, overall.path("recall_at_20").asDouble(), 0.0001);
    }
}
