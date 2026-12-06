package com.drivescope.repository;
import com.drivescope.domain.AnalysisJob;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;
public interface AnalysisJobRepository extends JpaRepository<AnalysisJob, UUID> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select j from AnalysisJob j where j.id = :id")
    java.util.Optional<AnalysisJob> lockById(UUID id);
    List<AnalysisJob> findByAssetId(UUID assetId);
    List<AnalysisJob> findByRequestedByIdOrderByCreatedAtDesc(UUID userId);
    List<AnalysisJob> findByAssetVehicleManufacturerOrganizationOrderByCreatedAtDesc(String organization);
}
