package com.drivescope.service;
import com.drivescope.config.StorageProperties;
import com.drivescope.domain.*;
import com.drivescope.repository.MediaAssetRepository;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.slf4j.*;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
@Service @Order(2) @RequiredArgsConstructor
public class NuScenesImportService implements CommandLineRunner {
    private final com.drivescope.security.InstallationGate installation;
 private final StorageProperties properties;private final MediaAssetRepository assets;private final ObjectMapper mapper;
 private static final Logger log=LoggerFactory.getLogger(NuScenesImportService.class);
 private final Map<String,Map<String,JsonNode>> tables=new HashMap<>();
 private final Map<String,List<JsonNode>> frames=new HashMap<>(),cameras=new HashMap<>(),annotations=new HashMap<>(),sensorData=new HashMap<>();
 private boolean loaded;
 public Path root(){return Path.of(properties.storageRoot()).toAbsolutePath().normalize().resolve("builtin/nuscenes/v1.0-mini");}
 public synchronized void load() throws IOException {
  if(loaded)return;
  if(!Files.isRegularFile(root().resolve("v1.0-mini/scene.json")))throw new IllegalArgumentException("nuScenes data is not ready. Run scripts/prepare_dataset.py");
  tables.clear();frames.clear();cameras.clear();annotations.clear();sensorData.clear();
  for(String table:List.of("scene","sample","sample_data","sample_annotation","instance","category","sensor","calibrated_sensor","ego_pose")) {
   Map<String,JsonNode> index=new LinkedHashMap<>();for(JsonNode n:mapper.readTree(root().resolve("v1.0-mini/"+table+".json").toFile())) index.put(n.path("token").asText(),n);tables.put(table,index);
  }
  for(JsonNode n:tables.get("sample").values()) frames.computeIfAbsent(n.path("scene_token").asText(),k->new ArrayList<>()).add(n);
  frames.values().forEach(list->list.sort(Comparator.comparingLong(n->n.path("timestamp").asLong())));
  for(JsonNode n:tables.get("sample_data").values()) if(n.path("is_key_frame").asBoolean()) { sensorData.computeIfAbsent(n.path("sample_token").asText(),k->new ArrayList<>()).add(n); if(n.path("filename").asText().startsWith("samples/CAM_")) cameras.computeIfAbsent(n.path("sample_token").asText(),k->new ArrayList<>()).add(n); }
  for(JsonNode n:tables.get("sample_annotation").values()) annotations.computeIfAbsent(n.path("sample_token").asText(),k->new ArrayList<>()).add(n);
  loaded=true;log.info("dataset=v1.0-mini scenes={} samples={}",tables.get("scene").size(),tables.get("sample").size());
 }
 public void run(String... args)throws Exception{
    if (installation.closing()) return;
if(Files.isRegularFile(root().resolve("v1.0-mini/scene.json")))importMini();}
 public synchronized int importMini()throws IOException{
  load();
  Map<String,MediaAsset> existing = new HashMap<>();
  for (var asset : assets.findByScopeOrderByCreatedAtDesc(AssetScope.BUILTIN)) {
   if ("v1.0-mini".equals(asset.getDatasetVersion())) existing.put(asset.getSceneToken(), asset);
  }
  int created = 0;
  for (JsonNode scene : tables.get("scene").values()) {
   String token = scene.path("token").asText();
   MediaAsset asset = existing.get(token);
   if (asset == null) {
    asset = new MediaAsset();
    asset.setOriginalName(scene.path("name").asText());
    asset.setRelativePath("builtin/nuscenes/v1.0-mini/scenes/" + token);
    asset.setContentType("application/x-nuscenes-scene");
    asset.setType(AssetType.NUSCENES_SCENE);
    asset.setScope(AssetScope.BUILTIN);
    asset.setDatasetVersion("v1.0-mini");
    asset.setSceneToken(token);
    created++;
   } else if (asset.getCapturedAt() != null && asset.getSourceId() != null) {
    continue;
   }
   JsonNode sample = tables.get("sample").get(scene.path("first_sample_token").asText());
   JsonNode timestamp = sample == null ? null : sample.get("timestamp");
   if (timestamp != null && timestamp.isIntegralNumber() && timestamp.canConvertToLong() && timestamp.asLong() > 0) {
    long micros = timestamp.asLong();
    asset.setCapturedAt(java.time.Instant.ofEpochSecond(micros / 1_000_000, (micros % 1_000_000) * 1_000));
   }
   if (!token.isBlank()) asset.setSourceId("nuScenes/v1.0-mini/" + token);
   assets.save(asset);
  }
  return created;
 }
 public List<JsonNode> scenes()throws IOException{load();return List.copyOf(tables.get("scene").values());}
 public JsonNode get(String table,String token)throws IOException{load();JsonNode n=tables.get(table).get(token);if(n==null)throw new NoSuchElementException("Data record does not exist");return n;}
 public List<JsonNode> frames(String token)throws IOException{get("scene",token);return List.copyOf(frames.getOrDefault(token,List.of()));}
 public ObjectNode sample(String token)throws IOException {
  JsonNode original=get("sample",token);ObjectNode out=original.deepCopy();ArrayNode cams=out.putArray("cameras");
  for(JsonNode n:cameras.getOrDefault(token,List.of())){JsonNode cal=get("calibrated_sensor",n.path("calibrated_sensor_token").asText());ObjectNode camera=cams.addObject();camera.put("token",n.path("token").asText());camera.set("timestamp",n.get("timestamp"));camera.put("channel",get("sensor",cal.path("sensor_token").asText()).path("channel").asText());camera.put("url","/api/datasets/media/"+n.path("token").asText());camera.put("width",n.path("width").asInt());camera.put("height",n.path("height").asInt());}
  ArrayNode sensors=out.putArray("sensors");for(JsonNode n:sensorData.getOrDefault(token,List.of())){JsonNode cal=get("calibrated_sensor",n.path("calibrated_sensor_token").asText());String channel=get("sensor",cal.path("sensor_token").asText()).path("channel").asText();if(channel.startsWith("RADAR")||channel.equals("LIDAR_TOP")){ObjectNode sensor=sensors.addObject();sensor.put("token",n.path("token").asText());sensor.put("channel",channel);sensor.put("url","/api/datasets/media/"+n.path("token").asText());sensor.put("timestamp",n.path("timestamp").asLong());}}
  ArrayNode anns=out.putArray("annotations");for(JsonNode n:annotations.getOrDefault(token,List.of())){ObjectNode ann=n.deepCopy();String category=get("instance",n.path("instance_token").asText()).path("category_token").asText();ann.put("category",get("category",category).path("name").asText());anns.add(ann);}
  out.put("source","nuScenes ground truth - dataset labels, not model predictions");return out;
 }
 public Path media(String token)throws IOException{JsonNode data=get("sample_data",token);Path path=root().resolve(data.path("filename").asText()).normalize();if(!path.startsWith(root())||!Files.isRegularFile(path)||!path.toRealPath().startsWith(root().toRealPath()))throw new IllegalArgumentException("Sensor file is missing or path is invalid");return path;}
 public ObjectNode sensorSummary(String sampleToken)throws IOException{ObjectNode out=mapper.createObjectNode();ArrayNode vehicles=out.putArray("vehicles");for(JsonNode n:annotations.getOrDefault(sampleToken,List.of())){ObjectNode v=vehicles.addObject();String category=get("instance",n.path("instance_token").asText()).path("category_token").asText();v.put("category",get("category",category).path("name").asText());v.set("translation",n.path("translation"));v.set("size",n.path("size"));v.put("lidarPoints",n.path("num_lidar_pts").asInt());v.put("radarPoints",n.path("num_radar_pts").asInt());}out.put("vehicleCount",vehicles.size());ArrayNode sensors=out.putArray("sensors");for(JsonNode n:sensorData.getOrDefault(sampleToken,List.of())){JsonNode cal=get("calibrated_sensor",n.path("calibrated_sensor_token").asText());String channel=get("sensor",cal.path("sensor_token").asText()).path("channel").asText();if(!channel.startsWith("RADAR")&&!channel.equals("LIDAR_TOP"))continue;Path p=media(n.path("token").asText());ObjectNode s=sensors.addObject();s.put("channel",channel);s.put("token",n.path("token").asText());if(channel.startsWith("RADAR")){RadarStats r=radarStats(p);s.put("pointCount",r.count);s.put("meanRangeMeters",round(r.range));s.put("meanRadialSpeedMps",round(r.speed));s.put("evidence","simulated radar point cloud");}else{s.put("pointCount",Math.max(0,(Files.size(p)-24)/20));s.put("evidence","simulated lidar point cloud");}}out.put("mode","nuScenes simulated sensor evidence");out.put("warning","This is dataset ground truth/sensor evidence, not live vehicle radar.");return out;}
 private double round(double v){return Math.round(v*100.0)/100.0;}
 private record RadarStats(int count,double range,double speed){}
 private RadarStats radarStats(Path p)throws IOException{byte[] all=Files.readAllBytes(p);int data=new String(all,0,Math.min(all.length,2048),java.nio.charset.StandardCharsets.US_ASCII).indexOf("DATA binary");int start=data<0?0:new String(all,0,data+32,java.nio.charset.StandardCharsets.US_ASCII).indexOf("\n",data)+1;int size=49,count=Math.max(0,(all.length-start)/size);double range=0,speed=0;for(int i=0;i<count;i++){ByteBuffer b=ByteBuffer.wrap(all,start+i*size,size).order(ByteOrder.LITTLE_ENDIAN);double x=b.getFloat(0),y=b.getFloat(4);range+=Math.sqrt(x*x+y*y);speed+=Math.sqrt(Math.pow(b.getFloat(19),2)+Math.pow(b.getFloat(23),2));}return new RadarStats(count,count==0?0:range/count,count==0?0:speed/count);}
 public synchronized String sceneForCaptureSource(String sourceId) {
  String prefix = "nuScenes/v1.0-mini/";
  if (!loaded || sourceId == null || !sourceId.startsWith(prefix)) return null;
  String token = sourceId.substring(prefix.length());
  JsonNode sample = tables.get("sample").get(token);
  if (sample == null) {
   JsonNode data = tables.get("sample_data").get(token);
   if (data != null) sample = tables.get("sample").get(data.path("sample_token").asText());
  }
  return sample == null ? null : sample.path("scene_token").asText(null);
 }
 public Path firstCamera(String sceneToken)throws IOException{String sample=get("scene",sceneToken).path("first_sample_token").asText();for(JsonNode cam:cameras.getOrDefault(sample,List.of())){JsonNode cal=get("calibrated_sensor",cam.path("calibrated_sensor_token").asText());if(get("sensor",cal.path("sensor_token").asText()).path("channel").asText().equals("CAM_FRONT"))return media(cam.path("token").asText());}throw new IllegalArgumentException("Scene is missing the front camera");}
 public ObjectNode summary(String sceneToken)throws IOException{JsonNode scene=get("scene",sceneToken);ObjectNode out=mapper.createObjectNode();out.put("mode","dataset-ground-truth");out.put("modelVersion","nuScenes-v1.0-mini-annotations");out.put("notice","Dataset label statistics, not model predictions");out.set("scene",scene);out.put("frameCount",frames(sceneToken).size());Map<String,Integer> counts=new TreeMap<>();for(JsonNode frame:frames(sceneToken))for(JsonNode ann:sample(frame.path("token").asText()).path("annotations"))counts.merge(ann.path("category").asText(),1,Integer::sum);out.set("annotationCounts",mapper.valueToTree(counts));out.put("countMeaning","Cumulative labels across frames, not unique object count");return out;}
}
