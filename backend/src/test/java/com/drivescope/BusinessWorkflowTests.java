package com.drivescope;
import com.drivescope.domain.*;
import com.drivescope.repository.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringBootTest @AutoConfigureMockMvc
class BusinessWorkflowTests {
 @Autowired MockMvc mvc;@Autowired ObjectMapper mapper;@Autowired UserRepository users;@Autowired MediaAssetRepository assets;@Autowired AnalysisJobRepository jobs;@Autowired VehicleRepository vehicles;
 @Autowired ReviewCaseRepository reviews;

 private MediaAsset reviewAsset(String name, String scene, String organization) {
  MediaAsset asset = new MediaAsset();
  asset.setOriginalName(name);
  asset.setSceneToken(scene);
  asset.setOrganization(organization);
  asset.setContentType("image/png");
  asset.setRelativePath("tests/" + asset.getId());
  asset.setScope(AssetScope.USER_UPLOAD);
  asset.setType(AssetType.IMAGE);
  asset.setOwner(users.findByUsername("driver").orElseThrow());
  return assets.save(asset);
 }

 private AnalysisJob finishedJob(MediaAsset asset) {
  AnalysisJob job = new AnalysisJob();
  job.setAsset(asset);
  job.setRequestedBy(asset.getOwner());
  job.setStatus(JobStatus.COMPLETED);
  return jobs.save(job);
 }

 private JsonNode getJson(String path, String token, int expectedStatus) throws Exception {
  var response = mvc.perform(get(path).header("Authorization", "Bearer " + token))
      .andExpect(status().is(expectedStatus)).andReturn().getResponse();
  return mapper.readTree(response.getContentAsByteArray());
 }

 @Test void reviewGroupsRespectAssetAndOrganizationIdentity() throws Exception {
  String reviewer = login("reviewer");
  String org = "Demo Automotive Group";
  var first = finishedJob(reviewAsset("frame.png", null, org));
  var second = finishedJob(reviewAsset("frame.png", null, org));
  var sceneOne = finishedJob(reviewAsset("front.jpg", "scene-token", org));
  var sceneTwo = finishedJob(reviewAsset("left.jpg", "scene-token", org));
  var other = finishedJob(reviewAsset("front.jpg", "scene-token", "Other Organization"));
  var candidates = getJson("/api/reviews/candidates", reviewer, 200).findValuesAsText("id");
  assertTrue(candidates.containsAll(List.of(first.getId().toString(), second.getId().toString(), other.getId().toString())));
  assertEquals(1, candidates.stream().filter(id -> id.equals(sceneOne.getId().toString()) || id.equals(sceneTwo.getId().toString())).count());
  String review = post("/api/reviews/reviewer-flag", reviewer, Map.of("jobId", first.getId(), "reason", "Check frame"), 200).path("id").asText();
  assertEquals(List.of(first.getId().toString()), getJson("/api/reviews/"+review+"/scene-jobs",reviewer,200).findValuesAsText("id"));
  var remaining = getJson("/api/reviews/candidates", reviewer, 200).findValuesAsText("id");
  assertTrue(remaining.contains(second.getId().toString()));
  assertFalse(remaining.contains(first.getId().toString()));
 }

 @Test void retainsLegacyAndNewCorrectionsAndLocksClosedHistory() throws Exception {
  String reviewer = login("reviewer"), driver = login("driver");
  var job = finishedJob(reviewAsset("review-history.png", null, "Demo Automotive Group"));
  String reviewId = post("/api/reviews", driver, Map.of("jobId", job.getId(), "reason", "Check evidence"), 200).path("id").asText();
  var legacy = reviews.findById(UUID.fromString(reviewId)).orElseThrow();
  legacy.setCorrectedSummary("Previous assessment");
  legacy.setCorrectedLabels("Previous evidence");
  legacy.setCorrectedDirections("Previous follow-up");
  legacy.setCorrectedRiskLevel("LOW");
  reviews.save(legacy);
  String base = "/api/reviews/" + reviewId;
  assertEquals("Previous evidence", getJson(base+"/corrections", reviewer, 200).at("/0/labels").asText());
  getJson(base+"/corrections", driver, 403);
  Map<String,String> body = Map.of("summary","Updated assessment","riskLevel","MEDIUM","labels","Updated evidence","directions","Updated follow-up");
  var update = put(base+"/correction").header("Authorization","Bearer "+reviewer)
      .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
  mvc.perform(update).andExpect(status().isOk());
  var history = getJson(base+"/corrections", reviewer, 200);
  assertEquals(2, history.size());
  assertTrue(history.at("/0/recordedAt").isNull());
  assertEquals("Previous follow-up", history.at("/0/directions").asText());
  assertEquals("Updated follow-up", history.at("/1/directions").asText());
  assertEquals("Updated evidence", history.at("/1/labels").asText());
  assertEquals(users.findByUsername("reviewer").orElseThrow().getId().toString(), history.at("/1/reviewerId").asText());
  assertNotNull(Instant.parse(history.at("/1/recordedAt").asText()));
  post(base+"/decision", reviewer, Map.of("status","CONFIRMED","resolution","Evidence checked"), 200);
  post(base+"/decision", reviewer, Map.of("status","CLOSED","resolution","Complete"), 200);
  mvc.perform(update).andExpect(status().isBadRequest());
  assertEquals(history, getJson(base+"/corrections", reviewer, 200));
 }
 String login(String name)throws Exception{return mapper.readTree(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("username",name,"password","12345")))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("token").asText();}
 JsonNode post(String url,String token,Object body,int status)throws Exception{return mapper.readTree(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url).header("Authorization","Bearer "+token).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andExpect(status().is(status)).andReturn().getResponse().getContentAsString());}
 @Test void vehicleBindingReviewApprovalAndTransfer()throws Exception {
  String enterprise=login("enterprise"),driver=login("driver"),reviewer=login("reviewer"),researcher=login("researcher");
  String code="TEST-"+UUID.randomUUID();
  JsonNode registered=post("/api/vehicles",enterprise,Map.of("vehicleCode",code,"modelName","Workflow test"),200);
  String vehicleId=registered.path("vehicle").path("id").asText(),secret=registered.path("bindingCode").asText();
  post("/api/vehicles/bind",driver,Map.of("vehicleCode",code,"organization","Wrong Organization","bindingCode",secret),400);
  post("/api/vehicles/bind",driver,Map.of("vehicleCode",code,"organization","Demo Automotive Group","bindingCode",secret),200);
  post("/api/vehicles/bind",driver,Map.of("vehicleCode",code,"organization","Demo Automotive Group","bindingCode",secret),400);
  MediaAsset a=new MediaAsset();a.setOriginalName("workflow.png");a.setContentType("image/png");a.setRelativePath("tests/"+UUID.randomUUID());a.setOrganization("Demo Automotive Group");a.setOwner(users.findByUsername("driver").orElseThrow());a.setVehicle(vehicles.findById(UUID.fromString(vehicleId)).orElseThrow());a.setScope(AssetScope.USER_UPLOAD);a.setType(AssetType.IMAGE);assets.save(a);
  AnalysisJob j=new AnalysisJob();j.setAsset(a);j.setRequestedBy(a.getOwner());j.setStatus(JobStatus.COMPLETED);j.setResultJson("{}");jobs.save(j);
  String id=post("/api/reviews",driver,Map.of("jobId",j.getId(),"reason","Missed vehicle"),200).path("id").asText();
  String repeated=post("/api/reviews",driver,Map.of("jobId",j.getId(),"reason","Missed vehicle"),200).path("id").asText();
  assertEquals(id,repeated,"Repeated feedback must reference the same review");
  post("/api/reviews/"+id+"/decision",driver,Map.of("status","CONFIRMED","resolution","Unauthorized"),403);
  post("/api/reviews/"+id+"/decision",reviewer,Map.of("status","CONFIRMED","resolution","Checked input and labels"),200);
  mvc.perform(put("/api/reviews/"+id+"/correction").header("Authorization","Bearer "+driver).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("summary","Unauthorized edit","riskLevel","HIGH","labels","","directions","")))).andExpect(status().isForbidden());
  mvc.perform(put("/api/reviews/"+id+"/correction").header("Authorization","Bearer "+reviewer).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("summary","Human-only corrected scene","riskLevel","MEDIUM","labels","car x 2","directions","front traffic")))).andExpect(status().isOk());
  post("/api/reviews/"+id+"/research",researcher,Map.of("text","Add to regression sample"),200);
  String driverCases=mvc.perform(get("/api/reviews").header("Authorization","Bearer "+driver)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertFalse(driverCases.contains("Human-only corrected scene"));assertFalse(driverCases.contains("Checked input and labels"));assertFalse(driverCases.contains("Add to regression sample"));
  String notice=post("/api/reviews/"+id+"/notices",reviewer,Map.of("content","Test high-risk notice","scope","MODEL","risk","HIGH"),200).path("id").asText();
  String base="/api/reviews/notices/"+notice;
  post(base+"/publish",enterprise,Map.of(),400);
  post(base+"/submit",reviewer,Map.of(),200);
  post(base+"/approve",reviewer,Map.of("approve",true,"reason","Self approval"),403);
  post(base+"/approve",enterprise,Map.of("approve",true,"reason","Sufficient evidence"),200);
  mvc.perform(put(base).header("Authorization","Bearer "+reviewer).contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Updated version\",\"scope\":\"MODEL\",\"risk\":\"HIGH\"}")).andExpect(status().isOk());
  post(base+"/publish",enterprise,Map.of(),400);
  post(base+"/submit",reviewer,Map.of(),200);post(base+"/approve",enterprise,Map.of("approve",true,"reason","Approved new version"),200);post(base+"/publish",enterprise,Map.of(),200);post(base+"/publish",enterprise,Map.of(),400);
  String published=mvc.perform(get("/api/reviews/notices").header("Authorization","Bearer "+driver)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertTrue(published.contains(notice));
  post("/api/vehicles/"+vehicleId+"/transfer",driver,Map.of("reason","Unauthorized"),403);
  post("/api/vehicles/"+vehicleId+"/transfer",enterprise,Map.of("reason","Test transfer"),200);assertNull(vehicles.findById(UUID.fromString(vehicleId)).orElseThrow().getOwner());
 }
 @Test void organizationIsolationExpiredAssetsAndSessionRevocation()throws Exception{
  String enterprise=login("enterprise"),driver=login("driver");
  MediaAsset a=new MediaAsset();a.setOriginalName("private.png");a.setContentType("image/png");a.setRelativePath("tests/"+UUID.randomUUID());a.setScope(AssetScope.USER_UPLOAD);a.setOrganization("Other Organization");a.setOwner(users.findByUsername("admin").orElseThrow());assets.save(a);
  mvc.perform(get("/api/assets/"+a.getId()+"/content").header("Authorization","Bearer "+enterprise)).andExpect(status().isForbidden());
  AnalysisJob j=new AnalysisJob();j.setAsset(a);j.setRequestedBy(a.getOwner());j.setStatus(JobStatus.COMPLETED);jobs.save(j);
  mvc.perform(get("/api/jobs/"+j.getId()).header("Authorization","Bearer "+enterprise)).andExpect(status().isForbidden());mvc.perform(get("/api/files/jobs/"+j.getId()).header("Authorization","Bearer "+enterprise)).andExpect(status().isForbidden());
  a.setOwner(users.findByUsername("driver").orElseThrow());a.setExpiresAt(Instant.now().minusSeconds(1));assets.save(a);
  mvc.perform(get("/api/assets/"+a.getId()+"/content").header("Authorization","Bearer "+driver)).andExpect(status().isForbidden());
  post("/api/auth/logout",driver,Map.of(),200);mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+driver)).andExpect(status().isForbidden());
 }
 @Test void sharedDatasetDoesNotExposeOtherUsersExperiments()throws Exception{
  MediaAsset a=new MediaAsset();a.setOriginalName("shared scene");a.setContentType("application/x-nuscenes-scene");a.setRelativePath("tests/"+UUID.randomUUID());a.setScope(AssetScope.BUILTIN);a.setType(AssetType.NUSCENES_SCENE);assets.save(a);
  AnalysisJob j=new AnalysisJob();j.setAsset(a);j.setRequestedBy(users.findByUsername("researcher").orElseThrow());j.setStatus(JobStatus.COMPLETED);jobs.save(j);
  String driver=login("driver");
  mvc.perform(get("/api/jobs/"+j.getId()).header("Authorization","Bearer "+driver)).andExpect(status().isForbidden());
  mvc.perform(get("/api/files/jobs/"+j.getId()).header("Authorization","Bearer "+driver)).andExpect(status().isForbidden());
  String visible=mvc.perform(get("/api/jobs").header("Authorization","Bearer "+driver)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertFalse(visible.contains(j.getId().toString()));
 }

}
