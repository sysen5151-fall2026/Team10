package com.drivescope.controller;
import com.drivescope.domain.*;
import com.drivescope.dto.AssetDtos.AssetView;
import com.drivescope.dto.AssetDtos.UploadView;
import com.drivescope.repository.MediaAssetRepository;
import com.drivescope.repository.VehicleRepository;
import com.drivescope.security.CurrentUser;
import com.drivescope.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.*;

@RestController @RequestMapping("/api/assets") @RequiredArgsConstructor
public class AssetController {
    private final MediaAssetRepository assets; private final VehicleRepository vehicles; private final StorageService storage; private final AssetAccessService access;
    @PostMapping(value="/upload",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public UploadView upload(@RequestPart("file") MultipartFile file, @RequestParam(defaultValue="false") boolean temporary,
                            @RequestParam(required=false) UUID vehicleId,
                            @RequestParam(required=false) String capturedAt,
                            @RequestParam(required=false) String sourceId) throws IOException {
        AppUser user = CurrentUser.require();
        Vehicle vehicle = vehicleId == null ? null : vehicles.findById(vehicleId).orElseThrow();
        if (vehicle != null && user.getRole() != UserRole.ADMIN && !vehicle.getOwner().getId().equals(user.getId()))
            throw new org.springframework.security.access.AccessDeniedException("This vehicle does not belong to the current user");
        if (user.getRole()==UserRole.DRIVER && vehicle==null) throw new IllegalArgumentException("Drivers must select a bound vehicle first");
        var capture = CaptureMetadata.parse(capturedAt, sourceId);
        return UploadView.accepted(storage.store(file, user, temporary ? AssetScope.TEMPORARY : AssetScope.USER_UPLOAD, vehicle, capture));
    }
    @GetMapping public List<AssetView> list() {
        AppUser user=CurrentUser.require();
        return assets.findAll().stream().filter(a->access.canRead(user,a)).map(AssetView::from).toList();
    }
    @GetMapping("/{id}/content") public ResponseEntity<Resource> content(@PathVariable UUID id) {
        MediaAsset asset=assets.findById(id).orElseThrow(); access.requireRead(CurrentUser.require(),asset); if(asset.getExpiresAt()!=null&&asset.getExpiresAt().isBefore(java.time.Instant.now()))throw new IllegalArgumentException("Temporary file has expired"); Resource r=storage.resource(asset);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(asset.getContentType())).header(HttpHeaders.CONTENT_DISPOSITION,"inline; filename=\""+asset.getOriginalName().replace("\"","")+"\"").body(r);
    }
}
