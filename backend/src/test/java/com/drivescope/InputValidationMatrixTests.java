package com.drivescope;

import com.drivescope.repository.AnalysisJobRepository;
import com.drivescope.repository.MediaAssetRepository;
import com.drivescope.service.AnalysisService;
import com.drivescope.service.StorageService;
import com.drivescope.service.WorkerClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:input-matrix", "drivescope.max-upload-bytes=524288000"})
@AutoConfigureMockMvc
class InputValidationMatrixTests {
    private static final String CAPTURED = "2025-01-02T03:04:05Z";
    private static final String SOURCE = "matrix-camera-1";
    @TempDir static Path storage;
    @TempDir static Path fixtures;
    @DynamicPropertySource
    static void storageDirectory(DynamicPropertyRegistry registry) {
        registry.add("drivescope.storage-root", () -> storage.toString());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired MediaAssetRepository assets;
    @Autowired AnalysisJobRepository jobs;
    @Autowired StorageService files;
    @MockBean AnalysisService analysis;
    @MockBean WorkerClient worker;
    private String token;

    @BeforeEach void login() throws Exception {
        var response = mvc.perform(post("/api/auth/login").contentType("application/json")
                        .content("{\"username\":\"researcher\",\"password\":\"12345\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        token = "Bearer " + mapper.readTree(response.getContentAsString()).get("token").asText();
    }

    private record Input(String label, MockMultipartFile file, String captureTime, String source, String expectedCode) {
        @Override public String toString() { return label; }
    }

    private static Input media(String label, String filename, String mime, byte[] content, String code) {
        return new Input(label, new MockMultipartFile("file", filename, mime, content), CAPTURED, SOURCE, code);
    }

    private static byte[] image(String format, int width, int height) throws Exception {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var output = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, format, output));
        return output.toByteArray();
    }

    private static byte[] video(String filename, String codec) throws Exception {
        var output = fixtures.resolve(filename);
        var log = fixtures.resolve(filename + ".log");
        var process = new ProcessBuilder("ffmpeg", "-nostdin", "-v", "error", "-y", "-f", "lavfi", "-i",
                "color=black:size=32x32:rate=2", "-frames:v", "2", "-c:v", codec, "-threads", "1",
                output.toString()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Timed out generating " + filename);
            assertEquals(0, process.exitValue(), () -> "Could not create " + output + "; see " + log);
        } finally {
            process.destroyForcibly();
        }
        return Files.readAllBytes(output);
    }

    static Stream<Input> matrix() throws Exception {
        var png = MediaTestFixture.png();
        var jpeg = image("jpeg", 32, 24);
        var mp4 = video("h264.mp4", "libx264");
        var mov = video("h264.mov", "libx264");
        var avi = video("mjpeg.avi", "mjpeg");
        var otherCodec = video("mpeg4.mp4", "mpeg4");
        // 8x8 black RGB image, Pillow Image.new("RGB",(8,8)).save(output,format="WEBP").
        var webp = Base64.getDecoder().decode("UklGRiQAAABXRUJQVlA4IBgAAAAwAQCdASoIAAgAAUAmJaQAA3AA/v02aAA=");
        // Exercise the declared multipart length at the production limit without allocating 500 MiB.
        var oversized = new MockMultipartFile("file", "above-limit.png", "image/png", png.getBytes()) {
            @Override public long getSize() { return 524_288_001L; }
        };
        return Stream.of(
                media("01 JPEG", "frame.jpg", "image/jpeg", jpeg, "VALID"),
                new Input("02 PNG", png, CAPTURED, SOURCE, "VALID"),
                media("03 H.264 MP4", "clip.mp4", "video/mp4", mp4, "VALID"),
                media("04 H.264 MOV", "clip.mov", "video/quicktime", mov, "VALID"),
                media("05 WebP", "frame.webp", "image/webp", webp, "VALID"),
                media("06 MJPEG AVI", "clip.avi", "video/x-msvideo", avi, "VALID"),
                media("07 exact 1920x1080", "boundary.png", "image/png", image("png",1920,1080), "VALID"),
                media("08 width above 1920", "wide.png", "image/png", image("png",1921,1080), "RESOLUTION_LIMIT"),
                media("09 height above 1080", "tall.png", "image/png", image("png",32,1081), "RESOLUTION_LIMIT"),
                new Input("10 missing capture time", png, null, SOURCE, "MISSING_CAPTURE_TIME"),
                new Input("11 missing source ID", png, CAPTURED, null, "MISSING_SOURCE_ID"),
                new Input("12 malformed capture time", png, "2025-02-30T00:00:00Z", SOURCE, "INVALID_CAPTURE_TIME"),
                media("13 missing MIME", "frame.jpg", null, jpeg, "UNSUPPORTED_FORMAT"),
                media("14 unsupported MIME", "frame.jpg", "application/octet-stream", jpeg, "UNSUPPORTED_FORMAT"),
                media("15 MIME and signature disagree", "frame.png", "image/png", jpeg, "UNSUPPORTED_FORMAT"),
                media("16 extension and MIME disagree", "frame.jpg", "image/png", png.getBytes(), "UNSUPPORTED_FORMAT"),
                media("17 truncated PNG pixels", "short.png", "image/png",
                        Arrays.copyOf(png.getBytes(), 45), "CORRUPT_MEDIA"),
                media("18 truncated H.264 MP4", "short.mp4", "video/mp4",
                        Arrays.copyOf(mp4, mp4.length / 2), "CORRUPT_MEDIA"),
                media("19 MPEG-4 Part 2 in MP4", "other.mp4", "video/mp4", otherCodec, "UNSUPPORTED_FORMAT"),
                new Input("20 declared 500 MiB plus one", oversized, CAPTURED, SOURCE, "SIZE_LIMIT"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("matrix")
    void validatesMediaAtUpload(Input input) throws Exception {
        long filesBefore = storedFileCount();
        long rowsBefore = assets.count();
        var request = multipart("/api/assets/upload").file(input.file());
        request.header("Authorization", token);
        if (input.captureTime() != null) request.param("capturedAt", input.captureTime());
        if (input.source() != null) request.param("sourceId", input.source());
        boolean valid = input.expectedCode().equals("VALID");
        var response = mvc.perform(request).andReturn().getResponse();
        var body = mapper.readTree(response.getContentAsString());
        String state = valid ? "ACCEPTED" : "REJECTED";
        System.out.printf(Locale.ROOT, "INPUT_MATRIX case=%s bytes=%d expected=%s/%s actual=%s/%s http=%d%n",
                input.label(), input.file().getSize(), state, input.expectedCode(),
                body.path("state").asText(), body.path("code").asText(), response.getStatus());
        assertEquals(valid ? 200 : 400, response.getStatus(), body.toString());
        assertEquals(state, body.path("state").asText(), body.toString());
        assertEquals(input.expectedCode(), body.path("code").asText(), body.toString());
        int delta = valid ? 1 : 0;
        assertEquals(rowsBefore + delta, assets.count());
        assertEquals(filesBefore + delta, storedFileCount());
        if (valid) {
            var asset = assets.findById(UUID.fromString(body.get("id").asText())).orElseThrow();
            assertArrayEquals(input.file().getBytes(), Files.readAllBytes(files.resolve(asset.getRelativePath())));
            assertEquals(SOURCE, asset.getSourceId());
            assertEquals(CAPTURED, asset.getCapturedAt().toString());
        }
        verifyNoInteractions(worker, analysis);
    }

    private long storedFileCount() throws Exception {
        try (var paths = Files.walk(storage)) {
            return paths.filter(Files::isRegularFile).count();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/jobs", "/api/experiments", "/api/realtime/frame"})
    void changedBytesAreRejectedBeforeDispatch(String route) throws Exception {
        // JPEG COM segments allow two equally sized, fully decodable files with different bytes.
        byte[] jpeg = image("jpeg", 32, 24);
        var stream = new ByteArrayOutputStream();
        stream.write(jpeg, 0, 2);
        stream.write(new byte[]{(byte)0xff, (byte)0xfe, 0, 3, 'A'});
        stream.write(jpeg, 2, jpeg.length - 2);
        byte[] bytes = stream.toByteArray();
        var original = new MockMultipartFile("file", "same-size.jpg", "image/jpeg", bytes);
        var response = mvc.perform(multipart("/api/assets/upload").file(original)
                        .param("capturedAt", CAPTURED).param("sourceId", SOURCE).header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse();
        var id = UUID.fromString(mapper.readTree(response.getContentAsString()).get("id").asText());
        var asset = assets.findById(id).orElseThrow();
        bytes[6] = 'B';
        Files.write(files.resolve(asset.getRelativePath()), bytes);
        long before = jobs.count();
        mvc.perform(post(route).header("Authorization", token).contentType("application/json")
                        .content("{\"assetId\":\"" + id + "\",\"modelKey\":\"yolov8n\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.state").value("REJECTED"))
                .andExpect(jsonPath("$.code").value("INPUT_CHANGED"));
        assertEquals(before, jobs.count());
        verifyNoInteractions(worker, analysis);
        System.out.printf("INPUT_DISPATCH path=%s sameLength=true expected=INPUT_CHANGED actual=INPUT_CHANGED jobsAdded=0%n", route);
    }
}
