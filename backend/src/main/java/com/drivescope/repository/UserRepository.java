package com.drivescope.repository;
import com.drivescope.domain.AppUser;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;
import java.util.UUID;
public interface UserRepository extends JpaRepository<AppUser, UUID> {
    long countByEnabledTrue();
    Optional<AppUser> findByUsername(String username);
    @Lock(LockModeType.PESSIMISTIC_WRITE) Optional<AppUser> findLockedByUsername(String username);
    @Lock(LockModeType.PESSIMISTIC_WRITE) Optional<AppUser> findLockedById(UUID id);
}
