package com.drivescope.service;
import com.drivescope.domain.*;
import com.drivescope.repository.AuditEventRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
@Service @RequiredArgsConstructor
public class AuditService {
 private final AuditEventRepository events;
 public void record(AppUser user,String org,String action,Object id,String detail) {
  save(user,org,action,id,detail,"SUCCESS");
 }
 public void rejected(AppUser user,String action,Object id,int status) {
  save(user,user==null?null:user.getOrganization(),action,id,"HTTP "+status,"REJECTED");
 }
 private void save(AppUser user,String org,String action,Object id,String detail,String outcome) {
  AuditEvent e=new AuditEvent(); e.setActorId(user==null?null:user.getId()); e.setActorName(user==null?"anonymous":user.getUsername());e.setOrganization(org);
  e.setOutcome(outcome);e.setAction(action);e.setResourceId(String.valueOf(id));e.setDetail(detail);e.setRequestId(MDC.get("requestId"));events.save(e);
 }
}
