package com.drivescope;

import com.drivescope.config.StorageProperties;
import com.drivescope.service.StorageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class StorageGuardrailTests {
    @TempDir Path root;

    @Test void rejectsProductLevelOversizeMediaBeforeWriting() throws Exception {
        var service = new StorageService(new StorageProperties(root.toString(), 1, "http://localhost", 4), mock(), mock());
        var file = new MockMultipartFile("file", "scene.mp4", "video/mp4", new byte[]{1,2,3,4,5});
        assertThrows(IllegalArgumentException.class, () -> service.store(file, null, null, null));
        assertEquals(0, countFiles(root));
    }

    @Test void missingMimeRejectedBeforeWriting() throws Exception {
        var service = new StorageService(new StorageProperties(root.toString(), 1, "http://localhost", 4), mock(), mock());
        var file = new MockMultipartFile("file","scene.png",null,new byte[]{1});
        assertThrows(IllegalArgumentException.class, () -> service.store(file,null,null,null));
        assertEquals(0,countFiles(root));
    }

    @Test void exactLimitPreservesUploadMetadataAndBytes() throws Exception {
        var repository=mock(com.drivescope.repository.MediaAssetRepository.class);
        org.mockito.Mockito.when(repository.save(org.mockito.ArgumentMatchers.any())).thenAnswer(call -> call.getArgument(0));
        var service=new StorageService(new StorageProperties(root.toString(),1,"http://localhost",4),repository,mock());
        var owner=new com.drivescope.domain.AppUser();
        byte[] bytes={1,2,3,4};
        var file=new MockMultipartFile("file","scene.png","image/png",bytes);
        var asset=service.store(file,owner,com.drivescope.domain.AssetScope.TEMPORARY,null);
        assertEquals(owner,asset.getOwner());
        assertNotNull(asset.getCreatedAt());
        assertEquals("scene.png",asset.getOriginalName());
        assertEquals("image/png",asset.getContentType());
        assertEquals(4,asset.getSizeBytes());
        assertArrayEquals(bytes,Files.readAllBytes(service.resolve(asset.getRelativePath())));
    }

    @Test void rejectsMimeMismatchAndUnsupportedMedia() {
        var service = new StorageService(new StorageProperties(root.toString(), 1, "http://localhost", 100), mock(), mock());
        var file = new MockMultipartFile("file", "scene.mp4", "application/octet-stream", new byte[]{1});
        assertThrows(IllegalArgumentException.class, () -> service.store(file, null, null, null));
    }

    @Test void rejectsSymlinkEscapeAndNormalizedTraversal() throws Exception {
        var service = new StorageService(new StorageProperties(root.toString(), 1, "http://localhost", 100), mock(), mock());
        Path outside = Files.createTempDirectory("drivescope-outside");
        Files.writeString(outside.resolve("escape.txt"), "outside");
        Path link = root.resolve("uploads");
        Files.createDirectories(root);
        try {
            Files.createSymbolicLink(link, outside);
            assertThrows(SecurityException.class, () -> service.resolve("uploads/escape.txt"));
        } finally { Files.deleteIfExists(link); Files.deleteIfExists(outside.resolve("escape.txt")); Files.deleteIfExists(outside); }
    }

    private long countFiles(Path path) throws Exception {
        if (!Files.exists(path)) return 0;
        try (var stream = Files.walk(path)) { return stream.filter(Files::isRegularFile).count(); }
    }
}
