package com.drivescope.repository;
import com.drivescope.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;
import java.time.Instant;
public interface MediaAssetRepository extends JpaRepository<MediaAsset, UUID> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select a from MediaAsset a where a.id = :id")
    java.util.Optional<MediaAsset> lockById(UUID id);
    List<MediaAsset> findByScopeOrderByCreatedAtDesc(AssetScope scope);
    List<MediaAsset> findByOwnerIdOrderByCreatedAtDesc(UUID ownerId);
    List<MediaAsset> findByOrganizationOrderByCreatedAtDesc(String organization);
    List<MediaAsset> findByVehicleManufacturerOrganizationOrderByCreatedAtDesc(String organization);
    List<MediaAsset> findByScopeAndExpiresAtBefore(AssetScope scope, Instant expiresAt);
}
