package com.drivescope.controller;
import com.drivescope.domain.AppUser;
import com.drivescope.dto.AdminDtos.CreateUserRequest;
import com.drivescope.dto.AuthDtos.UserView;
import com.drivescope.repository.*;
import com.drivescope.service.AuthService;
import com.drivescope.service.NuScenesImportService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController @RequestMapping("/api/admin") @RequiredArgsConstructor @PreAuthorize("hasRole('ADMIN')")
public class AdminController {
    private final OrganizationRepository organizations; private final com.drivescope.service.AuditService audit; private final UserRepository users; private final MediaAssetRepository assets; private final AnalysisJobRepository jobs; private final PasswordEncoder encoder; private final NuScenesImportService nuScenes; private final AuthSessionRepository sessions;
    public record DisableRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=500) String reason) {}
    @GetMapping("/users") public List<UserView> users() { return users.findAll().stream().map(AuthService::view).toList(); }
    @PostMapping("/users") public UserView create(@Valid @RequestBody CreateUserRequest r) { AppUser u=new AppUser();u.setUsername(r.username());u.setPasswordHash(encoder.encode(r.password()));u.setDisplayName(r.displayName());u.setRole(r.role());u.setOrganization(r.organization());if(r.role()==null)throw new IllegalArgumentException("Choose a role");if(java.util.Set.of(com.drivescope.domain.UserRole.ENTERPRISE_ADMIN,com.drivescope.domain.UserRole.RESEARCHER,com.drivescope.domain.UserRole.REVIEWER).contains(r.role())){if(r.organization()==null||r.organization().isBlank())throw new IllegalArgumentException("Staff accounts must belong to an organization");var org=organizations.findAll().stream().filter(o->o.getName().equals(r.organization())).findFirst().orElseGet(()->{var o=new com.drivescope.domain.Organization();o.setName(r.organization());return organizations.save(o);});u.setEnterprise(org);}users.save(u);audit.record(com.drivescope.security.CurrentUser.require(),u.getOrganization(),"USER_CREATE",u.getId(),u.getRole().name());return AuthService.view(u); }
    /** Lifecycle transition (SRD-1.6.7): disable an account, revoke every open session and audit the decision. */
    @PostMapping("/users/{id}/disable") @org.springframework.transaction.annotation.Transactional
    public UserView disable(@PathVariable java.util.UUID id, @Valid @RequestBody DisableRequest r) {
        AppUser actor=com.drivescope.security.CurrentUser.require();
        AppUser u=users.findById(id).orElseThrow();
        if(u.getId().equals(actor.getId())) throw new IllegalArgumentException("Administrators cannot disable their own account");
        u.setEnabled(false); users.save(u);
        var open=sessions.findAll().stream().filter(s->s.getUser().getId().equals(id)).toList();
        sessions.deleteAll(open);
        audit.record(actor,u.getOrganization(),"USER_DISABLE",id,r.reason()+"; sessions revoked="+open.size());
        return AuthService.view(u);
    }
    @GetMapping("/overview") public Object overview() { return java.util.Map.of("users",users.count(),"assets",assets.count(),"jobs",jobs.count(),"scope","GLOBAL"); }
    @PostMapping("/datasets/nuscenes/import-mini") public Object importMini() throws Exception { return java.util.Map.of("created",nuScenes.importMini(),"version","v1.0-mini"); }
}
