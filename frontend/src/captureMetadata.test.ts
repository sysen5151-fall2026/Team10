import { describe, expect, it } from 'vitest'
import { datasetCapture, frameCapture } from './captureMetadata'

describe('capture provenance', () => {
  it('adds playback position to the recording clock and retains its source', () => {
    const start = { capturedAt: '2025-12-31T23:59:59.000-05:00', sourceId: 'cam-west' }
    expect(frameCapture(start, 1.25)).toEqual({ capturedAt: '2026-01-01T05:00:00.250Z', sourceId: 'cam-west' })
  })

  it.each(['2026-02-30T00:00:00Z', '2026-01-01T00:00:00', '2026-01-01T24:00:00Z', '2026-01-01T00:00:00+18:01'])(
    'rejects a recording clock that cannot be used for a frame: %s', capturedAt => {
      expect(() => frameCapture({ capturedAt, sourceId: 'cam-west' }, 0)).toThrow()
    })

  it('retains all six microsecond digits and the selected dataset record', () => {
    expect(datasetCapture(1_700_000_000_123_456, 'camera-record')).toEqual({
      capturedAt: '2023-11-14T22:13:20.123456Z',
      sourceId: 'nuScenes/v1.0-mini/camera-record',
    })
  })
})
