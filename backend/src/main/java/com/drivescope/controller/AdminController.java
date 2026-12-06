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
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.UUID;

@RestController @RequestMapping("/api/admin") @RequiredArgsConstructor @PreAuthorize("hasRole('ADMIN')")
public class AdminController {
    private final AuthService auth;
    private final OrganizationRepository organizations; private final com.drivescope.service.AuditService audit; private final UserRepository users; private final MediaAssetRepository assets; private final AnalysisJobRepository jobs; private final PasswordEncoder encoder; private final NuScenesImportService nuScenes;
    @GetMapping("/users") public List<UserView> users() { return users.findAll().stream().map(AuthService::view).toList(); }
    @PutMapping("/users/{id}/deactivate")
    public UserView deactivate(@PathVariable UUID id) {
        return auth.deactivate(id);
    }
    @Transactional
    @PostMapping("/users") public UserView create(@Valid @RequestBody CreateUserRequest r) { AppUser u=new AppUser();u.setUsername(r.username());u.setPasswordHash(encoder.encode(r.password()));u.setDisplayName(r.displayName());u.setRole(r.role());u.setOrganization(r.organization());if(r.role()==null)throw new IllegalArgumentException("Choose a role");if(java.util.Set.of(com.drivescope.domain.UserRole.ENTERPRISE_ADMIN,com.drivescope.domain.UserRole.RESEARCHER,com.drivescope.domain.UserRole.REVIEWER).contains(r.role())){if(r.organization()==null||r.organization().isBlank())throw new IllegalArgumentException("Staff accounts must belong to an organization");var org=organizations.findAll().stream().filter(o->o.getName().equals(r.organization())).findFirst().orElseGet(()->{var o=new com.drivescope.domain.Organization();o.setName(r.organization());return organizations.save(o);});u.setEnterprise(org);}users.save(u);audit.record(com.drivescope.security.CurrentUser.require(),u.getOrganization(),"USER_CREATE",u.getId(),u.getRole().name());return AuthService.view(u); }
    @GetMapping("/overview") public Object overview() { return java.util.Map.of("users",users.count(),"assets",assets.count(),"jobs",jobs.count(),"scope","GLOBAL"); }
    @Transactional(rollbackFor = Exception.class)
    @PostMapping("/datasets/nuscenes/import-mini") public Object importMini() throws Exception {
        int created = nuScenes.importMini();
        audit.record(com.drivescope.security.CurrentUser.require(), null, "DATASET_IMPORT", "v1.0-mini", "created=" + created);
        return java.util.Map.of("created", created, "version", "v1.0-mini");
    }
}
