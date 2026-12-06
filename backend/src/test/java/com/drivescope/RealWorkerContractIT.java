package com.drivescope.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Generate these inference results with scripts/ch13/generate_worker_contract.py before running this IT. */
class RealWorkerContractIT {
    @TestFactory List<DynamicTest> realWorkerOutputsAndMutations() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Path directory = Path.of(System.getProperty("workerContractDir", "target/worker-contract"));
        JsonNode cases = mapper.readTree(directory.resolve("cases.json").toFile());
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonNode scenario : cases) {
            String name = scenario.get("name").textValue();
            tests.add(DynamicTest.dynamicTest(name, () -> {
                String source = scenario.get("source").textValue();
                JsonNode value = mapper.readTree(directory.resolve(source + ".json").toFile());
                if (scenario.has("pointer")) {
                    String pointer = scenario.get("pointer").textValue();
                    int cut = pointer.lastIndexOf('/');
                    ObjectNode parent = (ObjectNode) value.at(pointer.substring(0, cut));
                    String key = pointer.substring(cut + 1);
                    if (scenario.has("value")) parent.set(key, scenario.get("value"));
                    else parent.remove(key);
                }
                if (scenario.get("valid").booleanValue()) {
                    assertDoesNotThrow(() -> AnalysisService.validateModelResult(value), name);
                } else {
                    assertThrows(IllegalArgumentException.class, () -> AnalysisService.validateModelResult(value), name);
                }
                System.out.println("CONTRACT PASS " + name);
            }));
        }
        return tests;
    }
}
