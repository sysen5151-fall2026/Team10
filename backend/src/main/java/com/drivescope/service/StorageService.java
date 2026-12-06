package com.drivescope.service;
import com.drivescope.config.StorageProperties;
import com.drivescope.domain.*;
import com.drivescope.repository.MediaAssetRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.*;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service @RequiredArgsConstructor
public class StorageService {
    private final StorageProperties properties; private final MediaAssetRepository assets; private final com.drivescope.repository.OrganizationRepository organizations;
    public MediaAsset store(MultipartFile file, AppUser owner, AssetScope scope, Vehicle vehicle, CaptureMetadata capture) throws IOException {
        checkSize(file.getSize());
        String contentType = file.getContentType();
        String extension = MediaInspector.extension(contentType, StringUtils.getFilenameExtension(file.getOriginalFilename()));
        Objects.requireNonNull(capture, "Capture metadata is required");
        UUID id = UUID.randomUUID();
        String section = scope == AssetScope.TEMPORARY ? "temporary" : "uploads";
        String relative = Path.of(section, owner.getId().toString(), LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy/MM")),
                                  id.toString(), "original." + extension).toString();
        Path target = resolve(relative);
        Files.createDirectories(target.getParent());
        boolean stored = false;
        try {
            try (var input = file.getInputStream()) { Files.copy(input, target); }
            long length = Files.size(target);
            checkSize(length);
            MediaInspector.validate(target, contentType);
            MediaAsset asset = new MediaAsset();
            asset.setId(id);
            asset.setOwner(owner);
            asset.setVehicle(vehicle);
            asset.setOrganization(vehicle == null ? owner.getOrganization() : vehicle.getManufacturerOrganization());
            asset.setOriginalName(Path.of(Objects.requireNonNullElse(file.getOriginalFilename(), "upload")).getFileName().toString());
            asset.setRelativePath(relative);
            asset.setContentType(contentType);
            asset.setSizeBytes(length);
            asset.setValidatedSha256(sha256(target));
            asset.setType(contentType.startsWith("image/") ? AssetType.IMAGE : AssetType.VIDEO);
            asset.setScope(scope);
            asset.setCapturedAt(capture.capturedAt());
            asset.setSourceId(capture.sourceId());
            if (scope == AssetScope.TEMPORARY) asset.setExpiresAt(Instant.now().plus(Duration.ofHours(properties.temporaryRetentionHours())));
            if (scope == AssetScope.USER_UPLOAD && asset.getOrganization() != null)
                organizations.findAll().stream().filter(o -> o.getName().equals(asset.getOrganization())).findFirst()
                    .ifPresent(o -> asset.setExpiresAt(Instant.now().plus(Duration.ofDays(o.getRetentionDays()))));
            MediaAsset saved = assets.save(asset);
            stored = true;
            return saved;
        } finally {
            if (!stored) {
                Files.deleteIfExists(target);
                Files.deleteIfExists(target.getParent());
            }
        }
    }

    void checkSize(long length) {
        if (length > properties.maxUploadBytes())
            throw new InputValidationException("SIZE_LIMIT", "Media file exceeds the configured upload limit");
        if (length == 0) throw new InputValidationException("CORRUPT_MEDIA", "The media file is empty");
    }

    static String sha256(Path file) throws IOException {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            try (var stream = new java.security.DigestInputStream(Files.newInputStream(file), digest)) {
                stream.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
    public Resource resource(MediaAsset asset) { return new FileSystemResource(resolve(asset.getRelativePath())); }
    public Path outputPath(UUID jobId) throws IOException { Path path = resolve(Path.of("outputs", jobId.toString(), "result.json").toString()); Files.createDirectories(path.getParent()); return path; }
    public Path resolve(String relative) {
        Path root = Path.of(properties.storageRoot()).toAbsolutePath().normalize(); Path result = root.resolve(relative).normalize();
        if (!result.startsWith(root)) throw new SecurityException("Invalid storage path");
        try {if(Files.exists(result)&&!result.toRealPath().startsWith(root.toRealPath()))throw new SecurityException("Invalid linked path");}catch(IOException e){throw new IllegalArgumentException("Storage path is unavailable");}return result;
    }
    public void delete(MediaAsset asset) throws IOException {
        Path file=resolve(asset.getRelativePath()); Files.deleteIfExists(file);
        Path parent=file.getParent(); if(parent!=null&&Files.isDirectory(parent))try(var entries=Files.list(parent)){if(entries.findAny().isEmpty())Files.deleteIfExists(parent);}
    }
}
