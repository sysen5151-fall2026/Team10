package com.drivescope.repository;
import com.drivescope.domain.AuthSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import java.util.Optional;
import java.util.UUID;
public interface AuthSessionRepository extends JpaRepository<AuthSession, String> {
    Optional<AuthSession> findByToken(String token);
    @Modifying
    @Query("delete from AuthSession s where s.user.id = :userId")
    int revokeAllForUser(UUID userId);
}
