package com.drivescope.service;
import com.drivescope.domain.*;
import com.drivescope.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.*;
import java.time.Instant;

@Component @RequiredArgsConstructor
public class TemporaryAssetCleaner {
 private final com.drivescope.security.InstallationGate installation;
 private final EvidenceDispositionService disposition;
 private final MediaAssetRepository assets;private final AnalysisJobRepository jobs;private final AuthSessionRepository sessions;private final StorageService storage;
 private static final Logger log=LoggerFactory.getLogger(TemporaryAssetCleaner.class);
 @Scheduled(fixedDelayString="PT1H") public void clean(){
  var lock = installation.requests.readLock();
  lock.lock();
  try { if (!installation.closing()) cleanActiveInstallation(); }
  finally { lock.unlock(); }
 }
 private void cleanActiveInstallation(){
  for(var pending:assets.findAll())if("DELETE_PENDING".equals(pending.getDisposition()))try{disposition.finishDelete(pending.getId());}catch(Exception e){log.warn("disposition_retry_pending asset_id={}",pending.getId());}
  for(var asset:assets.findAll())if(asset.getScope()!=AssetScope.BUILTIN&&"RETAINED".equals(asset.getDisposition())&&asset.getExpiresAt()!=null&&!asset.getExpiresAt().isAfter(Instant.now()))try{
   var linked=jobs.findByAssetId(asset.getId());
   if(!linked.isEmpty())continue; // Expiry restricts access. Governed bytes require an authorized disposal.
   storage.delete(asset);
  }catch(Exception e){log.warn("retention_cleanup_failed asset_id={} error={}",asset.getId(),e.getClass().getSimpleName());}
  sessions.findAll().stream().filter(s->!s.getExpiresAt().isAfter(Instant.now())).forEach(sessions::delete);
 }
}
