export interface CaptureMetadata {
  capturedAt: string
  sourceId: string
}

export function emptyCapture(): CaptureMetadata {
  return { capturedAt: '', sourceId: '' }
}

export function frameCapture(start: CaptureMetadata, seconds: number): CaptureMetadata {
  const parts = /^(\d{4}-\d{2}-\d{2})T([0-2]\d:[0-5]\d(?::[0-5]\d(?:\.\d{1,9})?)?)(Z|[+-]\d{2}:\d{2})$/i.exec(start.capturedAt)
  const millis = Date.parse(start.capturedAt)
  if (!parts || !Number.isFinite(millis)) throw new Error('Enter the capture start time with a UTC offset')
  const [, date, time, zone] = parts
  const localDate = new Date(date + 'T' + time + 'Z')
  // JavaScript normalizes a nonexistent date such as February 30 into the following month.
  if (localDate.toISOString().slice(0, 10) !== date || time.slice(0, 2) > '23' ||
      (zone.length > 1 && zone.slice(1) > '18:00')) {
    throw new Error('Invalid capture start time or UTC offset')
  }
  return { sourceId: start.sourceId, capturedAt: new Date(millis + seconds * 1000).toISOString() }
}

export function datasetCapture(micros: number, token: string): CaptureMetadata {
  if (!Number.isSafeInteger(micros) || micros <= 0 || !token) {
    throw new Error('The selected dataset record is missing capture metadata')
  }
  const millis = Math.floor(micros / 1000)
  const iso = new Date(millis).toISOString()
  const capturedAt = iso.slice(0, -1) + String(micros % 1000).padStart(3, '0') + 'Z'
  return { capturedAt, sourceId: 'nuScenes/v1.0-mini/' + token }
}
