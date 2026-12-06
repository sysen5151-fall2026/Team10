#!/usr/bin/env python3
"""Local YOLO worker. Only accepts paths under DriveScope storage; optional explicitly enabled vision LLM."""
import hashlib
import io
import json
import logging
import os
import secrets
import threading
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from collections import Counter, OrderedDict
from contextlib import ExitStack, contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
os.environ.setdefault('YOLO_CONFIG_DIR', str(ROOT / 'worker/.config'))
os.environ.setdefault('MPLCONFIGDIR', str(ROOT / 'worker/.config/matplotlib'))
import cv2
import numpy as np
from ultralytics import YOLO
try:
    from . import llm_adapter
except ImportError:
    import llm_adapter

def read_or_create_worker_token(path):
    path.parent.mkdir(parents=True, exist_ok=True)
    if not path.exists():
        # Publish a complete, owner-only token even if another worker starts concurrently.
        with tempfile.NamedTemporaryFile(mode='w', dir=path.parent, prefix='.worker-token-', delete=False) as tmp:
            tmp.write(secrets.token_urlsafe(32))
        try:
            os.link(tmp.name, path)
        except FileExistsError:
            pass
        finally:
            Path(tmp.name).unlink()
    token = path.read_text().strip()
    if not token:
        raise ValueError('The configured worker token file is empty')
    return token


TOKEN_FILE = ROOT / '.local/worker.token'
WORKER_TOKEN = os.environ.get('DRIVESCOPE_WORKER_TOKEN') or read_or_create_worker_token(TOKEN_FILE)

STORAGE = Path(os.environ.get('DRIVESCOPE_STORAGE_ROOT', ROOT / 'backend/data/storage')).resolve()
WEIGHTS = Path(os.environ.get('DRIVESCOPE_YOLO_WEIGHTS', ROOT / 'worker/models/yolov8n.pt')).resolve()
if not WEIGHTS.is_file():
    raise FileNotFoundError(f"Configured YOLO checkpoint is missing: {WEIGHTS}")
MODEL = YOLO(str(WEIGHTS))
VERSION = 'yolov8n-sha256:' + hashlib.sha256(WEIGHTS.read_bytes()).hexdigest()
SCHEMA_VERSION = 'drivescope-worker-result-v1'
LOCK = threading.Lock()
CACHE = OrderedDict()
logging.basicConfig(level=logging.INFO, format='%(asctime)s %(message)s')
MODEL.predict(np.zeros((640, 640, 3), dtype=np.uint8), device='cpu', verbose=False)

ROAD_USERS = {'car', 'truck', 'bus', 'motorcycle', 'bicycle', 'person'}
OLLAMA_MODEL_BY_PIPELINE = {'yolo-llm': 'gemma3:4b', 'yolo-llm-gemma3': 'gemma3:4b', 'yolo-llm-qwen25vl': 'qwen2.5vl:3b'}
CLRNET_ONNX = Path(os.environ.get('DRIVESCOPE_CLRNET_ONNX', ROOT / 'worker/models/clrnet.onnx')).resolve()
CLRNET_PTH = Path(os.environ.get('DRIVESCOPE_CLRNET_PTH', ROOT / 'worker/models/clrnet/culane_dla34.pth')).resolve()

def load_clrnet(onnx_path, pth_path):
    """Describe the same bytes used to initialize the optional lane model."""
    weights = onnx_path if onnx_path.is_file() else pth_path
    if not weights.is_file():
        return None, None, None
    try:
        contents = weights.read_bytes()
        digest = hashlib.sha256(contents).hexdigest()
        if weights == onnx_path:
            net = cv2.dnn.readNetFromONNX(np.frombuffer(contents, dtype=np.uint8))
            return net, None, dict(format='onnx', weightsSha256=digest, opencvVersion=cv2.__version__)

        import sys
        import torch
        sys.path.insert(0, str(ROOT / 'worker/third_party/CLRNet'))
        from clrnet.utils.config import Config
        from clrnet.models.registry import build_net
        clr_cfg = Config.fromfile(str(ROOT / 'worker/third_party/CLRNet/configs/clrnet/clr_dla34_culane.py'))
        clr_cfg.backbone.pretrained = False
        net = torch.nn.DataParallel(build_net(clr_cfg), device_ids=[])
        checkpoint = torch.load(io.BytesIO(contents), map_location='cpu')
        state = checkpoint.get('net', checkpoint)
        missing = net.load_state_dict(state, strict=False).missing_keys
        if set(missing).intersection(dict(net.named_parameters())):
            raise ValueError('The checkpoint is missing trained CLRNet parameters')
        net.eval()
        return net, clr_cfg, dict(format='pth-dla34-culane', weightsSha256=digest,
                                  configSha256=hashlib.sha256(clr_cfg.text.encode()).hexdigest(),
                                  torchVersion=str(torch.__version__), opencvVersion=cv2.__version__)
    except Exception as exc:
        logging.warning('CLRNet model at %s could not be loaded: %s', weights, exc)
        return None, None, None


CLRNET_NET, CLRNET_HEAD, CLRNET_MANIFEST = load_clrnet(CLRNET_ONNX, CLRNET_PTH)

def road_geometry(image):
    """Return a conservative classical lane/road corridor estimate, or insufficient evidence."""
    height, width = image.shape[:2]
    gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    edges = cv2.Canny(cv2.GaussianBlur(gray, (5, 5), 0), 55, 160)
    mask = np.zeros_like(edges)
    polygon = np.array([[(int(width*.08), height-1), (int(width*.92), height-1), (int(width*.60), int(height*.48)), (int(width*.40), int(height*.48))]], dtype=np.int32)
    cv2.fillPoly(mask, polygon, 255)
    lines = cv2.HoughLinesP(cv2.bitwise_and(edges, mask), 1, np.pi/180, threshold=max(22, width//28), minLineLength=max(28, width//14), maxLineGap=max(20, width//18))
    left, right = [], []
    if lines is not None:
        for x1, y1, x2, y2 in lines[:, 0]:
            dx = x2-x1
            if dx == 0: continue
            slope = (y2-y1)/dx
            if abs(slope) < .35: continue
            midpoint = (x1+x2)/2
            (left if slope < 0 and midpoint < width*.58 else right if slope > 0 and midpoint > width*.42 else []).append((x1,y1,x2,y2))
    if not left or not right:
        return {'status':'INSUFFICIENT_EVIDENCE','method':'classical-lane-boundary-estimate-v1','reason':'Both lane-boundary sides were not visible enough for a conservative road-corridor estimate.','laneSegmentsDetected':len(left)+len(right)}
    def fit(items, y):
        xs, ys = [], []
        for x1,y1,x2,y2 in items: xs += [x1,x2]; ys += [y1,y2]
        slope, intercept = np.polyfit(ys, xs, 1)
        return int(slope*y+intercept)
    horizon, bottom = int(height*.54), height-1
    points = [[fit(left,bottom),bottom],[fit(left,horizon),horizon],[fit(right,horizon),horizon],[fit(right,bottom),bottom]]
    if points[0][0] >= points[3][0] or points[1][0] >= points[2][0]:
        return {'status':'INSUFFICIENT_EVIDENCE','method':'classical-lane-boundary-estimate-v1','reason':'Detected line geometry did not form a plausible forward road corridor.','laneSegmentsDetected':len(left)+len(right)}
    return {'status':'AVAILABLE','method':'classical-lane-boundary-estimate-v1','reason':'Lane lines are estimated from visible lane-like edges; this is not a semantic segmentation model.','polygon':points,'laneLines':{'left':[points[0],points[1]],'right':[points[3],points[2]]},'overtakingGuidance':'Keep within the estimated lane corridor. Do not overtake from the side with an obstructed or low-confidence lane line.','laneSegmentsDetected':len(left)+len(right),'imageWidth':width,'imageHeight':height}

def clrnet_geometry(image):
    """Run an exported CLRNet ONNX model when supplied, with an explicit safe fallback.

    CLRNet checkpoints are not distributed in this repository. The ONNX adapter
    accepts a model whose first output is lane points shaped [lanes, points, 2]
    in normalized x/y coordinates. This keeps the product runnable without
    silently claiming that a classical estimate is CLRNet output.
    """
    if CLRNET_NET is None:
        fallback = road_geometry(image)
        fallback['status'] = 'UNAVAILABLE'
        fallback['method'] = 'clrnet-unavailable-classical-fallback-v1'
        fallback['warning'] = 'CLRNet could not be loaded. Showing the classical lane-boundary fallback.'
        return fallback
    height, width = image.shape[:2]
    if CLRNET_HEAD is not None:
        import torch
        # Match the checkpoint's validation pipeline: crop sky, resize BGR,
        # then scale to [0, 1]. get_lanes restores crop coordinates itself.
        cut = int(round(height * CLRNET_HEAD.cut_height / CLRNET_HEAD.ori_img_h))
        resized = cv2.resize(image[cut:, :, :], (CLRNET_HEAD.img_w, CLRNET_HEAD.img_h)).astype(np.float32) / 255.0
        tensor = torch.from_numpy(resized.transpose(2, 0, 1)).unsqueeze(0)
        with torch.no_grad():
            raw = CLRNET_NET({'img': tensor})
            lanes = CLRNET_NET.module.heads.get_lanes(raw)
        points = []
        for lane in (lanes[0] if lanes else []):
            lane_points = [[int(np.clip(float(x) * (width - 1), 0, width - 1)), int(np.clip(float(y) * (height - 1), 0, height - 1))] for x, y in lane.points]
            if len(lane_points) >= 2: points.append(lane_points)
        if len(points) >= 2:
            points.sort(key=lambda line: np.mean([p[0] for p in line]))
            left, right = points[0], points[-1]
            polygon = [left[-1], left[0], right[0], right[-1]]
            return {'status':'AVAILABLE','method':'clrnet-pth-dla34-v1','reason':'Lane lines predicted by the official CLRNet CULane DLA34 checkpoint.','polygon':polygon,'laneLines':{'left':[left[0],left[-1]],'right':[right[0],right[-1]]},'lanes':points,'overtakingGuidance':'Keep within the CLRNet lane corridor. Do not overtake across a solid or uncertain lane boundary.','laneCount':len(points),'imageWidth':width,'imageHeight':height}
        return {'status':'INSUFFICIENT_EVIDENCE','method':'clrnet-pth-dla34-v1','reason':'CLRNet returned fewer than two usable lane lines; any individual predictions are displayed.','laneCount':len(points),'lanes':points}
    blob = cv2.dnn.blobFromImage(cv2.resize(image, (800, 320)), 1/255.0, (800, 320), swapRB=True)
    CLRNET_NET.setInput(blob)
    raw = np.asarray(CLRNET_NET.forward())
    if raw.ndim == 4 and raw.shape[0] == 1:
        raw = raw[0]
    if raw.ndim != 3 or raw.shape[-1] < 2:
        raise ValueError('CLRNet ONNX output must be [lanes, points, 2] normalized lane points')
    lanes = []
    for lane in raw:
        points = [[int(np.clip(p[0], 0, 1) * (width - 1)), int(np.clip(p[1], 0, 1) * (height - 1))] for p in lane if p[1] >= 0]
        if len(points) >= 2: lanes.append(points)
    if len(lanes) < 2:
        return {'status':'INSUFFICIENT_EVIDENCE','method':'clrnet-onnx-v1','reason':'CLRNet did not return two usable lane boundaries.','laneCount':len(lanes)}
    left, right = lanes[0], lanes[-1]
    polygon = [left[-1], left[0], right[0], right[-1]]
    return {'status':'AVAILABLE','method':'clrnet-onnx-v1','reason':'Semantic lane boundaries estimated by the configured CLRNet ONNX model.','polygon':polygon,'lanes':lanes[:8],'laneCount':len(lanes),'imageWidth':width,'imageHeight':height}

def warnings_and_vehicle_info(detections, geometry, trajectories):
    counts = Counter(d['label'] for d in detections)
    vehicles = [{'type': label, 'count': count} for label, count in counts.items() if label in {'car','truck','bus','motorcycle','bicycle'}]
    warnings = []
    if geometry.get('status') == 'UNAVAILABLE': warnings.append({'level':'HIGH','code':'LANE_AREA_UNAVAILABLE','message':'Lane-area output is unavailable for this frame.'})
    elif geometry.get('status') != 'AVAILABLE': warnings.append({'level':'MEDIUM','code':'LANE_AREA_UNAVAILABLE','message':'Lane-line evidence is insufficient to estimate a reliable lane corridor.'})
    if geometry.get('warning'): warnings.append({'level':'MEDIUM','code':'LANE_MODEL_FALLBACK','message':geometry['warning']})
    if any(d['label'] in {'person','bicycle','motorcycle'} for d in detections): warnings.append({'level':'HIGH','code':'VULNERABLE_ROAD_USER','message':'A pedestrian, cyclist, or motorcycle is visible. Confirm distance and direction before changing lanes.'})
    if trajectories.get('predictions'): warnings.append({'level':'MEDIUM','code':'MOTION_CUE','message':'Continuous object motion was observed; review the short image-plane trajectory cue.'})
    if not warnings: warnings.append({'level':'LOW','code':'NO_SUPPORTED_ALERT','message':'No implemented visual-attention rule was triggered in this frame.'})
    return vehicles, warnings

def center(box): return ((box[0]+box[2])/2, (box[1]+box[3])/2)

def attach_tracks(frame_detections, frame_number, tracks, next_track):
    """Associate same-class boxes across adjacent frames; intentionally rejects wide frame gaps."""
    assigned = set()
    for item in frame_detections:
        label, box = item['label'], item['bbox']
        cx, cy = center(box); best = None; best_distance = float('inf')
        for track_id, track in tracks.items():
            if track['label'] != label or track_id in assigned or frame_number-track['lastFrame'] > 5: continue
            px, py = track['points'][-1]['center']; distance = np.hypot(cx-px,cy-py)
            diagonal = np.hypot(track['width'], track['height']) or 1
            if distance/diagonal < 1.25 and distance < best_distance: best, best_distance = track_id, distance
        if best is None:
            best = next_track[0]; next_track[0] += 1
            tracks[best] = {'label':label,'points':[],'lastFrame':frame_number,'width':box[2]-box[0],'height':box[3]-box[1]}
        track = tracks[best]; track['points'].append({'frame':frame_number,'center':[round(cx,2),round(cy,2)],'bbox':box}); track['lastFrame']=frame_number; track['width']=box[2]-box[0]; track['height']=box[3]-box[1]; assigned.add(best); item['trackId']=best

def track_summary(tracks, sampled):
    values=[]
    for track_id, track in tracks.items():
        if len(track['points']) < 2: continue
        start,end=track['points'][0],track['points'][-1]
        values.append({'trackId':track_id,'label':track['label'],'observations':len(track['points']),'firstFrame':start['frame'],'lastFrame':end['frame'],'displacementPixels':[round(end['center'][0]-start['center'][0],1),round(end['center'][1]-start['center'][1],1)]})
    return {'status':'INSUFFICIENT_EVIDENCE' if sampled else ('AVAILABLE' if values else 'INSUFFICIENT_EVIDENCE'),'method':'same-class-centroid-association-v1','reason':('Long-video representative frames are too far apart for reliable object tracking.' if sampled else 'Tracks require at least two nearby observations of the same class.'),'tracks':values[:80]}

def trajectory_summary(tracks, sampled):
    predictions=[]
    if not sampled:
        for track_id, track in tracks.items():
            points=track['points']
            if len(points)<3 or track['label'] not in ROAD_USERS: continue
            a,b=points[-2],points[-1]; gap=b['frame']-a['frame']
            if not (0 < gap <= 5 and 0 < a['frame'] - points[-3]['frame'] <= 5): continue
            vx=(b['center'][0]-a['center'][0])/gap; vy=(b['center'][1]-a['center'][1])/gap
            predictions.append({'trackId':track_id,'label':track['label'],'basisObservations':len(points),'horizonFrames':min(30,max(5,gap*6)),'projectedCenter':[round(b['center'][0]+vx*min(30,max(5,gap*6)),1),round(b['center'][1]+vy*min(30,max(5,gap*6)),1)],'method':'constant-image-velocity-v1'})
    return {'status':'AVAILABLE' if predictions else 'INSUFFICIENT_EVIDENCE','method':'constant-image-velocity-v1','reason':('Representative sampling does not provide continuous motion evidence.' if sampled else 'At least three nearby same-object observations are required; projections are image-plane estimates, not physical trajectories.'),'predictions':predictions[:50]}

def attention_risk(frame_detections, image_height, trajectories):
    if not frame_detections:
        return {'status':'INSUFFICIENT_EVIDENCE','level':'UNKNOWN','reason':'No supported object evidence was detected.','method':'visual-attention-rules-v1'}
    high = any(d['label'] in {'person','bicycle','motorcycle'} and d['bbox'][3] > image_height*.62 for d in frame_detections)
    dynamic = len(trajectories.get('predictions',[]))>0
    level='HIGH' if high else 'MEDIUM' if dynamic else 'LOW'
    return {'status':'AVAILABLE','level':level,'reason':('A vulnerable road user occupies the lower image region.' if high else 'At least one continuous track has a short image-plane projection.' if dynamic else 'Objects are visible, but no supported immediate visual-attention cue was found.'),'method':'visual-attention-rules-v1','limitations':'This is not a collision probability, control decision, or validated safety score.'}

def analyze(path, lane_model='classical'):
    """Execute F2.2 Analyze Perception and Trajectories.

    ICOM contract: input=validated road-scene media; control=F2.2, approved
    model/configuration, confidence and sampling limits; mechanism=C.1.2
    Perception and Tracking Engine (YOLO/tracking runtime); output=detections,
    tracks, candidate trajectories and processing metadata for F2.3/F2.4.
    Requirement anchors: 3.2.1, 3.2.2, 3.2.3, 3.2.5.
    """
    start = time.monotonic(); geometry_fn = clrnet_geometry if lane_model == 'clrnet' else road_geometry
    detections, counts, timings, tracks, frame_summaries = [], Counter(), [], {}, []
    next_track, last_geometry, last_frame_detections = [1], None, []
    is_video = path.suffix.lower() in {'.mp4', '.mov', '.avi'}
    frames = 0
    capture = cv2.VideoCapture(str(path)) if is_video else None
    if capture is not None and not capture.isOpened():
        raise ValueError('Cannot decode video')
    total_frames = int(capture.get(cv2.CAP_PROP_FRAME_COUNT)) if capture is not None else 1
    # Long recordings are sampled uniformly so normal uploads remain bounded while
    # still covering the beginning, middle and end of the complete recording.
    max_sampled_frames = 180
    sample_indices = None
    if is_video and total_frames > 600:
        sample_indices = [int(i) for i in np.linspace(0, total_frames - 1, max_sampled_frames)]
    try:
        while True:
            if time.monotonic() - start > 240:
                raise ValueError('Video processing exceeded 240 seconds; use a shorter clip')
            if capture is None:
                image = cv2.imread(str(path))
                if image is None:
                    raise ValueError('Cannot decode image')
            else:
                if sample_indices is not None and frames >= len(sample_indices):
                    break
                source_frame = sample_indices[frames] if sample_indices is not None else frames
                if sample_indices is not None:
                    capture.set(cv2.CAP_PROP_POS_FRAMES, source_frame)
                ok, image = capture.read()
                if not ok:
                    break
            frame_start = time.monotonic()
            prediction = MODEL.predict(image, device='cpu', verbose=False, conf=0.25, imgsz=640)[0]
            frame_detections=[]
            for box in prediction.boxes:
                label = prediction.names[int(box.cls[0])]
                counts[label] += 1
                item={'label': label, 'confidence': round(float(box.conf[0]), 4), 'bbox': [round(float(x), 2) for x in box.xyxy[0]], 'frame': source_frame if capture is not None else frames}
                frame_detections.append(item)
            current_frame = source_frame if capture is not None else frames
            attach_tracks(frame_detections, current_frame, tracks, next_track)
            if len(detections) < 500: detections.extend(frame_detections[:500-len(detections)])
            last_frame_detections, last_geometry = frame_detections, geometry_fn(image)
            last_frame_height = image.shape[0]
            frame_summaries.append({'frame': current_frame, 'detections': len(frame_detections), 'labels': dict(Counter(item['label'] for item in frame_detections)), 'averageConfidence': round(float(np.mean([item['confidence'] for item in frame_detections])), 4) if frame_detections else 0, 'roadGeometryStatus': last_geometry.get('status')})
            frames += 1
            timings.append(time.monotonic() - frame_start)
            if capture is None:
                break
    finally:
        if capture is not None:
            capture.release()
    if frames == 0:
        raise ValueError('No decodable frames')
    sampled = sample_indices is not None
    tracking=track_summary(tracks,sampled); trajectories=trajectory_summary(tracks,sampled); risk=attention_risk(last_frame_detections,last_frame_height,trajectories); vehicles,warnings=warnings_and_vehicle_info(last_frame_detections,last_geometry or {},trajectories)
    return {'schemaVersion': SCHEMA_VERSION, 'inputSha256': hashlib.sha256(path.read_bytes()).hexdigest(), 'mode': 'yolo-inference', 'modelVersion': VERSION, 'detections': detections, 'frameSummaries': frame_summaries, 'detectionCounts': dict(counts), 'detectedVehicles':vehicles, 'warnings':warnings, 'processedFrames': frames, 'totalFrames': total_frames, 'samplingMode': 'uniform' if sampled else 'all-frames', 'samplingCoverage': 'full-video' if sampled else 'complete', 'roadGeometry':last_geometry,'tracking':tracking,'trajectoryPrediction':trajectories,'visualAttentionRisk':risk,'evidenceLink': {'inputReference': str(path), 'modelVersion': VERSION, 'methods': {'roadGeometry': last_geometry.get('method'), 'tracking': tracking.get('method'), 'trajectory': trajectories.get('method')}},'elapsedSeconds': round(time.monotonic() - start, 3), 'frameLatencyP95Seconds': round(float(np.percentile(timings, 95)), 3), 'detectionDetailsTruncated': sum(counts.values()) > 500, 'notice': ('Long video analyzed using uniformly sampled frames across the full recording; counts are cumulative over sampled frames, not unique objects. Per-frame output is available in frameSummaries.' if sampled else 'YOLO detection with per-frame summaries, lane-area estimation, same-class image tracking, and short image-plane projection when temporal evidence is sufficient. It is advisory only, not a driving-control or calibrated collision-risk system.')}

def _read_frames(path):
    """Read the fixed input once so the two MS2 branches receive identical frames."""
    is_video = path.suffix.lower() in {'.mp4', '.mov', '.avi'}
    capture = cv2.VideoCapture(str(path)) if is_video else None
    if capture is not None and not capture.isOpened():
        raise ValueError('Cannot decode video')
    total = int(capture.get(cv2.CAP_PROP_FRAME_COUNT)) if capture is not None else 1
    indices = [int(i) for i in np.linspace(0, total - 1, 180)] if is_video and total > 600 else None
    frames = []
    try:
        while True:
            n = len(frames)
            if indices is not None and n >= len(indices): break
            if capture is None:
                image = cv2.imread(str(path)); source = 0
                if image is None: raise ValueError('Cannot decode image')
            else:
                source = indices[n] if indices is not None else n
                if indices is not None: capture.set(cv2.CAP_PROP_POS_FRAMES, source)
                ok, image = capture.read()
                if not ok: break
            frames.append((source, image))
            if capture is None: break
    finally:
        if capture is not None: capture.release()
    if not frames: raise ValueError('No decodable frames')
    return frames, total, indices is not None

def analyze_ms2(path, lane_model='classical'):
    """MS2: detection/tracking and drivable-area estimation execute concurrently.

    Timing intervals are wall-clock spans. Branch spans overlap; they must not be
    added together to derive end-to-end time. ``sync_wait`` is the time spent at
    the join after the first branch completed and before both branches completed.
    """
    overall = time.monotonic()
    frames, total_frames, sampled = _read_frames(path)
    validation_end = time.monotonic()

    def detect_branch():
        started = time.monotonic(); values = []
        for source, image in frames:
            prediction = MODEL.predict(image, device='cpu', verbose=False, conf=0.25, imgsz=640)[0]
            items=[]
            for box in prediction.boxes:
                items.append({'label': prediction.names[int(box.cls[0])], 'confidence': round(float(box.conf[0]),4), 'bbox':[round(float(x),2) for x in box.xyxy[0]], 'frame':source})
            values.append((source, image, items))
        return values, time.monotonic()-started

    def geometry_branch():
        started = time.monotonic(); geometry_fn = clrnet_geometry if lane_model == 'clrnet' else road_geometry; values=[(source, geometry_fn(image)) for source, image in frames]
        return values, time.monotonic()-started

    branch_start = time.monotonic()
    with ThreadPoolExecutor(max_workers=2, thread_name_prefix='ms2') as pool:
        detections_future = pool.submit(detect_branch)
        geometry_future = pool.submit(geometry_branch)
        detections, detection_seconds = detections_future.result()
        first_branch_done = time.monotonic()
        geometries, geometry_seconds = geometry_future.result()
        both_done = time.monotonic()
    branch_wall = both_done - branch_start
    sync_wait = max(0.0, both_done - first_branch_done)

    tracks, next_track, counts, flat = {}, [1], Counter(), []
    for source, _image, items in detections:
        for item in items: counts[item['label']] += 1
        attach_tracks(items, source, tracks, next_track)
        flat.extend(items)
    tracking_start = time.monotonic()
    tracking = track_summary(tracks, sampled)
    trajectory = trajectory_summary(tracks, sampled)
    tracking_seconds = time.monotonic() - tracking_start
    risk_start = time.monotonic()
    last_items = detections[-1][2]
    last_geometry = geometries[-1][1]
    risk = attention_risk(last_items, frames[-1][1].shape[0], trajectory); vehicles,warnings=warnings_and_vehicle_info(last_items,last_geometry,trajectory)
    risk_seconds = time.monotonic() - risk_start
    integration_start = time.monotonic()
    result = {'schemaVersion': SCHEMA_VERSION, 'inputSha256': hashlib.sha256(path.read_bytes()).hexdigest(), 'mode':'ms2-parallel-yolo-inference','modelVersion':VERSION,'detections':flat[:500], 'detectedVehicles':vehicles,'warnings':warnings,
      'detectionCounts':dict(counts),'processedFrames':len(frames),'totalFrames':total_frames,
      'samplingMode':'uniform' if sampled else 'all-frames','samplingCoverage':'full-video' if sampled else 'complete',
      'roadGeometry':last_geometry,'tracking':tracking,'trajectoryPrediction':trajectory,'visualAttentionRisk':risk,'evidenceLink': {'inputReference': str(path), 'modelVersion': VERSION},
      'elapsedSeconds':round(time.monotonic()-overall,3),'notice':'MS2 parallel branches: road-user detection/tracking branch and drivable-area estimation branch overlap. Advisory only.',
      'timing':{'clock':'process-local time.monotonic seconds','input_validation':round(validation_end-overall,6),
        'road_user_detection_tracking_branch':round(detection_seconds,6),'drivable_area_estimation_branch':round(geometry_seconds,6),
        'parallel_branch_wall_time':round(branch_wall,6),'sync_wait_join':round(sync_wait,6),
        'trajectory_risk':round(tracking_seconds+risk_seconds,6),'result_integration':round(time.monotonic()-integration_start,6),
        'end_to_end_worker':round(time.monotonic()-overall,6)}}
    return result

def runtime_config(key):
    cfg = dict(pipeline=key, detector=VERSION, device='cpu', confidence=0.25, imageSize=640,
               workerCodeSha256=hashlib.sha256(Path(__file__).read_bytes()).hexdigest())
    if key in OLLAMA_MODEL_BY_PIPELINE:
        settings = llm_adapter.config()
        if not settings.get('enabled') or settings['provider'] != 'ollama':
            raise ValueError('A versioned local Ollama model is required for experiment replay')
        import urllib.request
        with urllib.request.urlopen('http://127.0.0.1:11434/api/tags', timeout=3) as response:
            entries = json.load(response)['models']
        model = OLLAMA_MODEL_BY_PIPELINE[key]
        digest = next((m['digest'] for m in entries if m['name'] == model), None)
        if not digest:
            raise ValueError('Model digest unavailable')
        cfg.update(provider='ollama', model=model, digest=digest, temperature=0.0, numPredict=2200,
                   adapterCodeSha256=hashlib.sha256(Path(llm_adapter.__file__).read_bytes()).hexdigest())
    elif key == 'clrnet-yolov8n':
        if CLRNET_MANIFEST is None:
            raise ValueError('CLRNet is unavailable. Install a compatible CLRNet checkpoint and restart the worker before publishing this pipeline.')
        cfg['laneModel'] = dict(CLRNET_MANIFEST)
    elif key not in ('yolov8n', 'ms2-yolov8n'):
        raise ValueError('No reproducible configuration for this pipeline')
    return cfg


class WorkerAccess:
    """Keep a shared cross-process lease until the last protected response finishes."""
    def __init__(self):
        self.mutex = threading.Lock()
        self.active = 0
        self.handle = None

    @contextmanager
    def lease(self, storage, wait=False):
        with self.mutex:
            if self.active == 0:
                storage.mkdir(parents=True, exist_ok=True)
                handle = (storage / '.worker-access.lock').open('a+b')
                try:
                    if os.name == 'nt':
                        import msvcrt
                        handle.seek(0)
                        msvcrt.locking(handle.fileno(), msvcrt.LK_RLCK if wait else msvcrt.LK_NBRLCK, 1)
                    else:
                        import fcntl
                        fcntl.lockf(handle, fcntl.LOCK_SH if wait else fcntl.LOCK_SH | fcntl.LOCK_NB)
                    # Check under the same lock that the backend holds to publish retirement.
                    if os.path.lexists(storage / '.retired'):
                        raise PermissionError('Retired installation')
                except BaseException:
                    handle.close()
                    raise
                self.handle = handle
            self.active += 1
        try:
            yield
        finally:
            with self.mutex:
                self.active -= 1
                if self.active == 0:
                    self.handle.close()
                    self.handle = None


WORKER_ACCESS = WorkerAccess()


def publish_provider_inventory():
    """Publish identifiers only. Include dormant saved credentials and every supported deployment key."""
    providers = {name + ':environment' for name in ('ark', 'openai', 'qwen', 'nvidia')
                 if os.environ.get(name.upper() + '_API_KEY')}
    if os.path.lexists(llm_adapter.CONFIG_FILE):
        saved = json.loads(llm_adapter.CONFIG_FILE.read_text())
        if not isinstance(saved, dict):
            raise ValueError('Invalid provider credential configuration')
        if saved.get('apiKey'):
            provider = saved.get('provider')
            if provider not in llm_adapter.PROVIDERS:
                raise ValueError('Unknown saved credential provider')
            providers.add(provider + ':saved-config')
    with tempfile.NamedTemporaryFile(mode='w', dir=STORAGE, delete=False) as staged:
        staged_name = Path(staged.name)
        try:
            json.dump(sorted(providers), staged)
            staged.flush()
            os.fsync(staged.fileno())
        except BaseException:
            staged_name.unlink(missing_ok=True)
            raise
    try:
        os.replace(staged_name, STORAGE / '.provider-credentials.json')
    finally:
        staged_name.unlink(missing_ok=True)


class Handler(BaseHTTPRequestHandler):
    def respond(self, status, payload):
        data = json.dumps(payload, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)
    def do_GET(self):
        if self.path == '/health':
            if os.path.lexists(STORAGE / '.retired'):
                return self.respond(200, {'status': 'RETIRED'})
            return self.respond(200, {'status': 'UP', 'modelVersion': VERSION, 'device': 'cpu'})
        self.protected_request(self.protected_get)

    def do_POST(self):
        self.protected_request(self.protected_post)

    def protected_request(self, operation):
        if not secrets.compare_digest(self.headers.get('X-Worker-Token', ''), WORKER_TOKEN):
            return self.respond(403, {'error': 'Worker authentication required'})
        with ExitStack() as stack:
            try:
                stack.enter_context(WORKER_ACCESS.lease(STORAGE))
            except OSError:
                return self.respond(403, {'error': 'Worker service access is unavailable'})
            return operation()

    def protected_get(self):
        if self.path.startswith('/runtime/'):
            try:
                return self.respond(200, runtime_config(self.path.split('/')[-1]))
            except (OSError, ValueError, KeyError) as exc:
                return self.respond(422, {'error': str(exc)})
        if self.path == '/llm/status':
            return self.respond(200, llm_adapter.status())
        return self.respond(404, {'error': 'Not found'})

    def protected_post(self):
        if self.path == '/llm/config':
            try:
                length = int(self.headers.get('Content-Length', 0))
                if not 0 < length < 10000:
                    raise ValueError('Invalid config size')
                config = json.loads(self.rfile.read(length))
                with llm_adapter.CONFIG_LOCK:
                    # A crash after changing a credential must never leave an older, valid inventory.
                    (STORAGE / '.provider-credentials.json').unlink(missing_ok=True)
                    try:
                        result = llm_adapter.save_config(config)
                    finally:
                        publish_provider_inventory()
                return self.respond(200, result)
            except (ValueError, TypeError, AttributeError) as exc:
                return self.respond(400, {'error': str(exc)})
            except OSError:
                return self.respond(503, {'error': 'Provider configuration or credential inventory is unavailable'})
        if self.path != '/infer':
            return self.respond(404, {'error': 'Not found'})
        if not LOCK.acquire(blocking=False):
            return self.respond(503, {'error': 'Worker busy; retry later'})
        try:
            length = int(self.headers.get('Content-Length', 0))
            if not 0 < length < 8192:
                raise ValueError('Invalid request size')
            request = json.loads(self.rfile.read(length))
            if not isinstance(request, dict) or not isinstance(request.get('path'), str) or not request['path']:
                raise ValueError('Expected a nonempty media path')
            path = Path(request['path']).resolve()
            if not path.is_relative_to(STORAGE) or not path.is_file():
                raise ValueError('Input path outside storage or file missing')
            for field in ('jobId', 'requestId'):
                if not isinstance(request.get(field), str) or not request[field]:
                    raise ValueError(f'Expected a nonempty string for {field}')
            job_id = request['jobId']
            model_key = request.get('modelKey', 'yolov8n')
            if not isinstance(model_key, str) or model_key not in {'yolov8n', 'ms2-yolov8n', 'clrnet-yolov8n', *OLLAMA_MODEL_BY_PIPELINE}:
                raise ValueError('Unsupported worker modelKey')
            if 'expectedModelVersion' in request and request['expectedModelVersion'] != VERSION:
                raise ValueError('Active detector differs from approved release')
            use_llm = model_key in OLLAMA_MODEL_BY_PIPELINE
            key = (job_id, str(path), path.stat().st_mtime_ns, model_key)
            release = request.get('releaseConfiguration')
            if release is not None:
                if runtime_config(model_key) != release:
                    raise ValueError('Installed pipeline differs from published configuration')
                key += (json.dumps(release, sort_keys=True),)
            snapshot = None
            if request.get('experimentConfig'):
                snapshot = runtime_config(model_key)
                if snapshot != request['experimentConfig'] or hashlib.sha256(path.read_bytes()).hexdigest() != request.get('experimentInput'):
                    raise ValueError('Experiment model/configuration or input hash changed')
            expected_digest = request.get('validatedInputSha256')
            if expected_digest is not None:
                digest = hashlib.sha256()
                with path.open('rb') as media:
                    for chunk in iter(lambda: media.read(1024 * 1024), b''):
                        digest.update(chunk)
                if digest.hexdigest() != expected_digest:
                    raise ValueError('Stored media changed after input validation')
                key += (expected_digest,)
            result = CACHE.get(key)
            if result is None:
                lane_model = 'clrnet' if model_key == 'clrnet-yolov8n' else 'classical'
                result = analyze_ms2(path, lane_model) if model_key == 'ms2-yolov8n' else analyze(path, lane_model)
                if use_llm:
                    # Local language generation must not hold the CV model lock.
                    LOCK.release()
                    try:
                        result['llm'] = llm_adapter.analyze_scene(path, result, OLLAMA_MODEL_BY_PIPELINE[model_key])
                    finally:
                        LOCK.acquire()
                    result['notice'] = 'Real YOLO detection + LLM scene interpretation for sampled frames. Use LLM status to judge endpoint success; this is not autonomous-driving control or deterministic risk prediction.'
                if expected_digest is not None and result["inputSha256"] != expected_digest:
                    raise ValueError("Media changed during inference")
                CACHE[key] = result
                while len(CACHE) > 32:
                    CACHE.popitem(last=False)
            logging.info('request_id=%s job_id=%s frames=%s elapsed=%s', request.get('requestId'), job_id, result['processedFrames'], result['elapsedSeconds'])
            if release is not None and runtime_config(model_key) != release:
                raise ValueError("Published configuration changed during inference")
            if snapshot is not None and (runtime_config(model_key) != snapshot or result["inputSha256"] != request["experimentInput"]):
                raise ValueError("Experiment configuration or input changed during inference")
            self.respond(200, result)
        except (ValueError, KeyError, OSError) as exc:
            self.respond(422, {'error': str(exc)})
        except Exception:
            logging.exception('inference failed')
            self.respond(500, {'error': 'Model inference failed'})
        finally:
            LOCK.release()

if __name__ == '__main__':
    port = int(os.environ.get('DRIVESCOPE_WORKER_PORT', '8090'))
    if not os.path.lexists(STORAGE / '.retired'):
        try:
            with WORKER_ACCESS.lease(STORAGE, wait=True), llm_adapter.CONFIG_LOCK:
                (STORAGE / '.provider-credentials.json').unlink(missing_ok=True)
                publish_provider_inventory()
        except PermissionError:
            if not os.path.lexists(STORAGE / '.retired'):
                raise
    with ThreadingHTTPServer(('127.0.0.1', port), Handler) as server:
        print(f'YOLO worker ready on http://127.0.0.1:{server.server_address[1]}', flush=True)
        server.serve_forever()
