# Road Media Sources

Documentation boundary placeholder for **A.6 — Road Media Sources**, interface **I6 — Road Media + Metadata**, from Team 10 Section 1.5, Figure 1 and Table 4.

- Inbound to DriveScope Live: Road-scene images or video and acquisition metadata.
- Outbound from DriveScope Live: Media validation or acquisition status.

See the [context inventory](../docs/context.md) and [behavioral model mapping](../docs/model-traceability.md). This directory does not implement the interface.

## Upload and analysis admission

Submit `file`, `capturedAt` and `sourceId` as multipart fields to `POST /api/assets/upload`. A Driver also supplies the ID of a bound vehicle. Use the recording's original capture time with an explicit UTC offset, such as `2026-01-03T09:08:07-05:00`, and the camera, recording or dataset record identifier (1–255 characters after trimming). The API normalizes the time to UTC and stores both fields separately from upload time. For a sampled video frame the client adds its playback offset to recording start time. Built-in nuScenes records use the timestamps and identifiers in the source dataset.

An accepted upload returns the asset, `state=ACCEPTED` and `code=VALID`. A validation error returns `state=REJECTED`, a machine-readable `code` and a human-readable `error`.

| Reason code | Meaning |
| --- | --- |
| `MISSING_MEDIA` | The multipart request omitted the file. |
| `MISSING_CAPTURE_TIME`, `INVALID_CAPTURE_TIME` | Capture time is missing, malformed or lacks an offset. |
| `MISSING_SOURCE_ID`, `INVALID_SOURCE_ID` | Source identifier is empty or exceeds 255 characters. |
| `UNSUPPORTED_FORMAT`, `CORRUPT_MEDIA` | The declared format, container or codec is unsupported or inconsistent, or the media cannot be fully decoded. |
| `SIZE_LIMIT`, `RESOLUTION_LIMIT` | The upload exceeds the configured byte limit or a frame exceeds 1920 × 1080. |
| `INPUT_CHANGED` | Stored content differs from the fingerprint recorded on upload. |

The server accepts JPEG, PNG, WebP, H.264 MP4/MOV and AVI. The default upload limit is 524,288,000 bytes. Legacy uploads with unknown capture metadata remain available under their existing read permissions. To analyze one, re-upload it with its capture time and source ID.
