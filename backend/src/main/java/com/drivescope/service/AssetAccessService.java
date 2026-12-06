package com.drivescope.service;
import com.drivescope.domain.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
@Service
public class AssetAccessService {
 public boolean canRead(AppUser u,MediaAsset a){
  if(a.isWithdrawn())return false;
  if(a.getExpiresAt()!=null&&!a.getExpiresAt().isAfter(Instant.now()))return false;
  if(Set.of(UserRole.ADMIN,UserRole.REVIEWER,UserRole.RESEARCHER).contains(u.getRole())||a.getScope()==AssetScope.BUILTIN)return true;
  if(a.getOwner()!=null&&a.getOwner().getId().equals(u.getId()))return true;
  return u.getRole()!=UserRole.DRIVER&&u.getOrganization()!=null&&Objects.equals(u.getOrganization(),a.getOrganization());
 }
 public boolean canReadJob(AppUser u,AnalysisJob j){
  if(!canRead(u,j.getAsset()))return false;
  if(Set.of(UserRole.ADMIN,UserRole.REVIEWER,UserRole.RESEARCHER).contains(u.getRole())||j.getRequestedBy().getId().equals(u.getId()))return true;
  return u.getRole()!=UserRole.DRIVER && j.getAsset().getScope()!=AssetScope.BUILTIN && u.getOrganization()!=null && u.getOrganization().equals(j.getAsset().getOrganization());
 }
 public void requireJob(AppUser u,AnalysisJob j){if(!canReadJob(u,j))throw new AccessDeniedException("No permission to access this job");}
 public void requireRead(AppUser u,MediaAsset a){if(!canRead(u,a))throw new AccessDeniedException("No permission to access this data or it has expired");}
}
