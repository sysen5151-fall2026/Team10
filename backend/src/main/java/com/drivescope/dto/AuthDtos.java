package com.drivescope.dto;
import com.drivescope.domain.UserRole;
import jakarta.validation.constraints.NotBlank;
import java.util.UUID;
public final class AuthDtos {
    private AuthDtos() {}
    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}
    public record UserView(UUID id, String username, String displayName, UserRole role, String organization, boolean enabled) {}
    public record LoginResponse(String token, UserView user) {}
}
