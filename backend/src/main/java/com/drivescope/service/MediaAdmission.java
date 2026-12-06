package com.drivescope.service;

import com.drivescope.domain.AssetType;
import com.drivescope.domain.MediaAsset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Service
@RequiredArgsConstructor
public class MediaAdmission {
    public record Input(Path path, String sha256) {}
    private final StorageService storage;
    private final NuScenesImportService dataset;

    public Input verify(MediaAsset asset) {
        asset.requireCaptureMetadata();
        try {
            boolean scene = asset.getType() == AssetType.NUSCENES_SCENE;
            Path path = scene ? dataset.firstCamera(asset.getSceneToken()) : storage.resolve(asset.getRelativePath());
            if (!Files.isRegularFile(path)) throw new InputValidationException("CORRUPT_MEDIA", "Stored media is unavailable");
            long length = Files.size(path);
            storage.checkSize(length);
            String digest = StorageService.sha256(path);
            if (asset.getValidatedSha256() == null) {
                // Dataset cameras and historical files have no validated upload fingerprint.
                MediaInspector.validate(path, scene ? "image/jpeg" : asset.getContentType());
            } else if (!digest.equals(asset.getValidatedSha256()) || length != asset.getSizeBytes()) {
                throw new InputValidationException("INPUT_CHANGED", "Stored bytes differ from the validated upload");
            }
            return new Input(path, digest);
        } catch (IOException ex) {
            throw new InputValidationException("CORRUPT_MEDIA", "Stored media could not be read");
        }
    }
}
