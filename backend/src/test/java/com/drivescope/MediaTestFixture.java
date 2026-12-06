package com.drivescope;

import java.util.Base64;
import org.springframework.mock.web.MockMultipartFile;

final class MediaTestFixture {
    private MediaTestFixture() {}

    // One black RGB pixel, including the PNG signature, IHDR, compressed scanline and IEND.
    static MockMultipartFile png() {
        byte[] data = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNgYGAAAAAEAAH2FzhVAAAAAElFTkSuQmCC");
        return new MockMultipartFile("file", "one.png", "image/png", data);
    }
}
