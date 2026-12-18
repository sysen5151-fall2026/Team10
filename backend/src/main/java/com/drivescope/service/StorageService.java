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
    private static final Set<String> ALLOWED = Set.of("image/jpeg","image/png","image/webp","video/mp4","video/quicktime","video/x-msvideo");
    private final StorageProperties properties; private final MediaAssetRepository assets; private final com.drivescope.repository.OrganizationRepository organizations;
    public MediaAsset store(MultipartFile file, AppUser owner, AssetScope scope, Vehicle vehicle) throws IOException {
        if (file.isEmpty() || file.getContentType() == null || !ALLOWED.contains(file.getContentType())) throw new IllegalArgumentException("Only JPG/PNG/WebP/MP4/MOV/AVI files are supported");
        if (file.getSize() > properties.maxUploadBytes()) throw new IllegalArgumentException("Media file exceeds the configured upload limit");
        UUID id = UUID.randomUUID(); String extension = StringUtils.getFilenameExtension(file.getOriginalFilename());
        String section = scope == AssetScope.TEMPORARY ? "temporary" : "uploads";
        String relative = Path.of(section, owner.getId().toString(), LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy/MM")), id.toString(), "original" + (extension == null ? "" : "." + extension.toLowerCase())).toString();
        Path target = resolve(relative); Files.createDirectories(target.getParent());
        try (var input = file.getInputStream()) { Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING); }
        MediaAsset asset = new MediaAsset(); asset.setId(id); asset.setOwner(owner); asset.setVehicle(vehicle); asset.setOrganization(vehicle == null ? owner.getOrganization() : vehicle.getManufacturerOrganization()); asset.setOriginalName(Path.of(Objects.requireNonNullElse(file.getOriginalFilename(), "upload")).getFileName().toString()); asset.setRelativePath(relative); asset.setContentType(file.getContentType()); asset.setSizeBytes(file.getSize()); asset.setType(file.getContentType().startsWith("image/") ? AssetType.IMAGE : AssetType.VIDEO); asset.setScope(scope);
        if (scope == AssetScope.TEMPORARY) asset.setExpiresAt(Instant.now().plus(Duration.ofHours(properties.temporaryRetentionHours())));
        if(scope==AssetScope.USER_UPLOAD && asset.getOrganization()!=null) organizations.findAll().stream().filter(o->o.getName().equals(asset.getOrganization())).findFirst().ifPresent(o->asset.setExpiresAt(Instant.now().plus(Duration.ofDays(o.getRetentionDays()))));
        return assets.save(asset);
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
