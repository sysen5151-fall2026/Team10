package com.drivescope.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Inspect container bytes and decode every video frame before admitting media. */
final class MediaInspector {
    private static final Map<String, List<String>> EXTENSIONS = Map.of(
        "image/jpeg", List.of("jpg", "jpeg", "jpe"), "image/png", List.of("png"),
        "image/webp", List.of("webp"), "video/mp4", List.of("mp4", "m4v"),
        "video/quicktime", List.of("mov", "qt"), "video/x-msvideo", List.of("avi"));
    private static final byte[] PNG_SIGNATURE = HexFormat.of().parseHex("89504e470d0a1a0a");
    private static final byte[] PNG_END = HexFormat.of().parseHex("0000000049454e44ae426082");
    private static final ObjectMapper JSON = new ObjectMapper();

    private MediaInspector() {}

    static String extension(String contentType, String extension) {
        List<String> allowed = contentType == null ? null : EXTENSIONS.get(contentType);
        if (allowed == null) throw unsupported();
        if (extension == null || extension.isBlank()) return allowed.get(0);
        String value = extension.toLowerCase(Locale.ROOT);
        if (!allowed.contains(value)) throw unsupported();
        return value;
    }

    static void validate(Path file, String mime) throws IOException {
        extension(mime, null);
        String demuxer = inspectContainer(file, mime);
        Path output = Files.createTempFile("drivescope-probe-", ".out");
        try {
            probe(file, demuxer, output, "-show_entries", "stream=index,codec_name,width,height,nb_frames", "-of", "json");
            Map<Integer, Long> expected = new HashMap<>();
            for (JsonNode stream : JSON.readTree(output.toFile()).path("streams")) {
                if (demuxer.equals("mov") && !"h264".equals(stream.path("codec_name").asText())) throw unsupported();
                checkDimensions(stream.path("width").asInt(), stream.path("height").asInt());
                expected.put(stream.get("index").asInt(), stream.path("nb_frames").asLong(-1));
            }
            if (expected.isEmpty()) throw corrupt();
            probe(file, demuxer, output, "-show_frames", "-show_entries", "frame=stream_index,width,height:frame_side_data=", "-of", "csv=p=0");
            Map<Integer, Long> decoded = new HashMap<>();
            try (var lines = Files.newBufferedReader(output)) {
                String line;
                while ((line = lines.readLine()) != null) {
                    if (line.isBlank()) continue;
                    String[] fields = line.split(",", 4);
                    if (fields.length < 3) throw corrupt();
                    int index = Integer.parseInt(fields[0]);
                    if (!expected.containsKey(index)) throw corrupt();
                    checkDimensions(Integer.parseInt(fields[1]), Integer.parseInt(fields[2]));
                    decoded.merge(index, 1L, Long::sum);
                }
            } catch (NumberFormatException ex) {
                throw corrupt();
            }
            for (var track : expected.entrySet()) {
                long frames = decoded.getOrDefault(track.getKey(), 0L);
                if (frames == 0 || (track.getValue() > 0 && frames != track.getValue())) throw corrupt();
            }
        } finally {
            Files.deleteIfExists(output);
        }
    }

    private static String inspectContainer(Path path, String mime) throws IOException {
        try (var file = new RandomAccessFile(path.toFile(), "r")) {
            if (file.length() < 12) throw corrupt();
            byte[] head = new byte[12];
            file.readFully(head);
            String marker = new String(head, StandardCharsets.ISO_8859_1);
            if ((head[0] & 255) == 255 && (head[1] & 255) == 216) {
                if (!mime.equals("image/jpeg")) throw unsupported();
                file.seek(file.length() - 2);
                if (file.readUnsignedShort() != 0xffd9) throw corrupt();
                return "jpeg_pipe";
            }
            if (Arrays.equals(head, 0, 8, PNG_SIGNATURE, 0, 8)) {
                if (!mime.equals("image/png")) throw unsupported();
                file.seek(file.length() - PNG_END.length);
                byte[] tail = new byte[PNG_END.length];
                file.readFully(tail);
                if (!Arrays.equals(tail, PNG_END)) throw corrupt();
                return "png_pipe";
            }
            if (marker.startsWith("RIFF")) {
                boolean webp = marker.endsWith("WEBP");
                if (!(webp && mime.equals("image/webp") || marker.endsWith("AVI ") && mime.equals("video/x-msvideo"))) throw unsupported();
                file.seek(4);
                long declared = 8 + Integer.toUnsignedLong(Integer.reverseBytes(file.readInt()));
                if (declared > file.length() || webp && declared != file.length()) throw corrupt();
                return webp ? "webp_pipe" : "avi";
            }
            if (List.of("ftyp","wide","mdat","moov","free","skip").contains(marker.substring(4, 8))) {
                boolean quickTime = marker.startsWith("ftyp", 4) ? marker.endsWith("qt  ") : mime.equals("video/quicktime");
                if (!(quickTime ? "video/quicktime" : "video/mp4").equals(mime)) throw unsupported();
                // Check all top-level ISO box lengths, including an mdat truncated at the end.
                file.seek(0);
                while (file.getFilePointer() < file.length()) {
                    long start = file.getFilePointer();
                    long remaining = file.length() - start;
                    if (remaining < 8) throw corrupt();
                    long size = Integer.toUnsignedLong(file.readInt());
                    file.skipBytes(4);
                    if (size == 0) break;
                    if (size == 1) {
                        if (remaining < 16) throw corrupt();
                        size = file.readLong();
                    }
                    if (size < file.getFilePointer() - start || size > remaining) throw corrupt();
                    file.seek(start + size);
                }
                return "mov";
            }
            if (marker.startsWith("GIF8") || marker.startsWith("BM")) throw unsupported();
            throw corrupt();
        }
    }

    private static void checkDimensions(int width, int height) {
        if (width <= 0 || height <= 0) throw corrupt();
        if (width > 1920 || height > 1080)
            throw new InputValidationException("RESOLUTION_LIMIT", "Frames must fit within 1920 × 1080 pixels");
    }

    private static void probe(Path input, String demuxer, Path output, String... options) throws IOException {
        String executable = System.getenv().getOrDefault("DRIVESCOPE_FFPROBE", "ffprobe");
        var command = new ArrayList<>(List.of(executable, "-v", "error", "-err_detect", "crccheck+explode",
            "-protocol_whitelist", "file", "-f", demuxer, "-threads", "1", "-select_streams", "v"));
        command.addAll(List.of(options));
        command.add(input.toAbsolutePath().toString());
        Path errors = Files.createTempFile("drivescope-probe-", ".err");
        try {
            Process process;
            try {
                process = new ProcessBuilder(command).redirectOutput(output.toFile()).redirectError(errors.toFile()).start();
            } catch (IOException ex) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "FFprobe is required for media validation", ex);
            }
            try {
                if (!process.waitFor(5, TimeUnit.MINUTES))
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Media inspection timed out");
                if (process.exitValue() != 0 || Files.size(errors) > 0) throw corrupt();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IOException("Media inspection interrupted", ex);
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        } finally {
            Files.deleteIfExists(errors);
        }
    }

    private static InputValidationException corrupt() {
        return new InputValidationException("CORRUPT_MEDIA", "Media is incomplete or cannot be decoded");
    }

    private static InputValidationException unsupported() {
        return new InputValidationException("UNSUPPORTED_FORMAT", "Unsupported or conflicting media type, container or codec");
    }
}
