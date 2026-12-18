package com.drivescope.controller;

import com.drivescope.security.CurrentUser;
import com.drivescope.domain.AppUser;
import com.drivescope.dto.LlmEvidence;
import java.io.IOException;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.nio.file.*;

@RestController
@RequestMapping("/api/precomputed")
public class PrecomputedController {
    private Path root() {
        Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        if (cwd.getFileName() != null && cwd.getFileName().toString().equals("backend")) cwd = cwd.getParent();
        return cwd.resolve("artifacts/scenes/precomputed").normalize();
    }

    @GetMapping("/{scene}/{camera}")
    public ResponseEntity<FileSystemResource> image(@PathVariable String scene, @PathVariable String camera) {
        AppUser ignored = CurrentUser.require();
        if (!scene.matches("scene-[0-9]{4}") || !camera.matches("CAM_[A-Z_]+")) throw new IllegalArgumentException("Invalid preview key");
        Path path = root().resolve(scene).resolve(camera + ".jpg").normalize();
        if (!path.startsWith(root()) || !Files.isRegularFile(path)) throw new IllegalArgumentException("Prepared preview does not exist");
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore()).body(new FileSystemResource(path));
    }

    @GetMapping("/{scene}/{camera}/result")
    public ResponseEntity<String> result(@PathVariable String scene, @PathVariable String camera) throws IOException {
        AppUser viewer = CurrentUser.require();
        if (!scene.matches("scene-[0-9]{4}") || !camera.matches("CAM_[A-Z_]+")) throw new IllegalArgumentException("Invalid preview key");
        Path path = root().resolve(scene).resolve(camera + ".json").normalize();
        if (!path.startsWith(root()) || !Files.isRegularFile(path)) throw new IllegalArgumentException("Prepared result does not exist");
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore()).body(LlmEvidence.forViewer(Files.readString(path),viewer));
    }
}
