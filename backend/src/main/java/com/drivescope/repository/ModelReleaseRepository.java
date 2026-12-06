package com.drivescope.repository;
import com.drivescope.domain.ModelRelease;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface ModelReleaseRepository extends JpaRepository<ModelRelease,UUID> {
    Optional<ModelRelease> findFirstByPipelineAndStatusOrderByPublishedAtDesc(String pipeline,String status);
}
