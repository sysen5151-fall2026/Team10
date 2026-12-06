package com.drivescope;

import com.drivescope.domain.*;
import com.drivescope.repository.AnalysisJobRepository;
import com.drivescope.repository.MediaAssetRepository;
import com.drivescope.repository.OrganizationRepository;
import com.drivescope.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import com.sun.net.httpserver.HttpServer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {"drivescope.worker-url=http://127.0.0.1:18090","drivescope.inference-timeout=PT0.5S"})
class AsyncUnavailablePersistenceTests {
    @Autowired AnalysisService service;
    @Autowired ObjectMapper mapper;
    @MockBean AnalysisJobRepository jobs;
    @MockBean WorkerClient worker;
    @MockBean StorageService storage;
    @MockBean NuScenesImportService dataset;

    @Test void workerTimeoutStopsAfterThreeAttemptsWithSameJobId() throws Exception {
        var calls=new CopyOnWriteArrayList<String>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",18090),0);
        server.createContext("/infer", exchange -> {
            calls.add(mapper.readTree(exchange.getRequestBody()).path("jobId").asText());
            try {Thread.sleep(800);} catch(InterruptedException e){Thread.currentThread().interrupt();}
            exchange.close();
        });
        server.start();
        try {
            var asset=new MediaAsset();asset.setRelativePath("test.png");asset.setType(AssetType.IMAGE);
            var job=new AnalysisJob();job.setAsset(asset);job.setModelKey("yolov8n");
            job.setApprovedModelVersion("fixture");job.setReleaseConfiguration("{}");
            when(worker.token()).thenReturn("fixture");when(storage.resolve("test.png")).thenReturn(Path.of("test.png"));
            service.analyze(job);
            verify(jobs,timeout(12000).atLeastOnce()).save(argThat(j->j.getStatus()==JobStatus.FAILED));
            assertEquals(java.util.Collections.nCopies(3,job.getId().toString()),calls);
            assertEquals(3,job.getAttempts());assertNull(job.getResultJson());
        } finally {server.stop(0);}
    }

    @Test void asyncAnalysisPersistsCompletedJobWithClrnetUnavailable() throws Exception {
        Path input = Files.createTempFile("drivescope-e2e", ".jpg");
        Path output = Files.createTempFile("drivescope-e2e", ".json");
        String response = """
          {"schemaVersion":"drivescope-worker-result-v1","inputSha256":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855","evidenceLink":{"inputReference":"e2e.jpg","modelVersion":"yolov8n-sha256:test"},"notice":"Advisory only.","mode":"yolo-inference","modelVersion":"yolov8n-sha256:test","detections":[],
          "roadGeometry":{"status":"UNAVAILABLE","method":"clrnet-unavailable-classical-fallback-v1","reason":"CLRNet unavailable","warning":"fallback"},
          "tracking":{"status":"INSUFFICIENT_EVIDENCE","method":"same-class-centroid-association-v1","reason":"Need two observations"},
          "trajectoryPrediction":{"status":"INSUFFICIENT_EVIDENCE","method":"constant-image-velocity-v1","reason":"Need three observations"},
          "visualAttentionRisk":{"status":"INSUFFICIENT_EVIDENCE","level":"UNKNOWN"}}
          """;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 18090), 0);
        server.createContext("/infer", exchange -> { byte[] body=response.getBytes(); exchange.sendResponseHeaders(200, body.length); exchange.getResponseBody().write(body); exchange.close(); });
        server.start();
        try {
            when(worker.token()).thenReturn("test-token"); when(storage.resolve("uploads/input.jpg")).thenReturn(input); when(storage.outputPath(any())).thenReturn(output); when(storage.resolve("")).thenReturn(input.getParent());
            var saved = new CopyOnWriteArrayList<AnalysisJob>(); when(jobs.save(any())).thenAnswer(inv -> { saved.add(inv.getArgument(0)); return inv.getArgument(0); });
            MediaAsset asset = new MediaAsset(); asset.setRelativePath("uploads/input.jpg"); asset.setType(AssetType.IMAGE); asset.setOriginalName("input.jpg"); asset.setContentType("image/jpeg");
            AnalysisJob job = new AnalysisJob(); job.setId(UUID.randomUUID()); job.setAsset(asset); job.setModelKey("yolov8n");job.setApprovedModelVersion("yolov8n-sha256:test");job.setReleaseConfiguration("{}");
            service.analyze(job);
            long deadline=System.currentTimeMillis()+7000; while(System.currentTimeMillis()<deadline && job.getStatus()!=JobStatus.COMPLETED) Thread.sleep(50);
            assertEquals(JobStatus.COMPLETED, job.getStatus(), job.getErrorMessage()); assertTrue(saved.stream().anyMatch(j -> j.getResultJson()!=null && j.getResultJson().contains("clrnet-unavailable-classical-fallback-v1")));
            assertEquals("drivescope-worker-result-v1", job.getSchemaVersion()); assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", job.getInputSha256()); assertNotNull(job.getEvidenceLinkJson());
        } finally { server.stop(0); Files.deleteIfExists(input); Files.deleteIfExists(output); }
    }
}
