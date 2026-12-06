package com.drivescope.service;
import com.drivescope.domain.*;
import com.drivescope.dto.AuthDtos.*;
import com.drivescope.repository.*;
import com.drivescope.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.UUID;

@Service @RequiredArgsConstructor
public class AuthService {
    private final UserRepository users; private final AuthSessionRepository sessions; private final PasswordEncoder encoder;
    private final AuditService audit;
    @Transactional public LoginResponse login(LoginRequest request) {
        // Serialize session issuance with deactivation of the same account.
        AppUser user = users.findLockedByUsername(request.username()).filter(AppUser::isEnabled).orElseThrow(() -> new BadCredentialsException("Invalid username or password"));
        if (!encoder.matches(request.password(), user.getPasswordHash())) throw new BadCredentialsException("Invalid username or password");
        AuthSession session = sessions.save(new AuthSession(user));
        return new LoginResponse(session.getToken(), view(user));
    }
    @Transactional
    public UserView deactivate(UUID id) {
        AppUser actor = CurrentUser.require();
        if (id.equals(actor.getId())) throw new AccessDeniedException("You cannot deactivate your own account");
        AppUser target = users.findLockedById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        boolean wasEnabled = target.isEnabled();
        target.setEnabled(false);
        int revoked = sessions.revokeAllForUser(id);
        if (wasEnabled || revoked > 0) {
            audit.record(actor, target.getOrganization(), "USER_DEACTIVATE", id, "sessionsRevoked=" + revoked);
        }
        return view(target);
    }

    public static UserView view(AppUser u) { return new UserView(u.getId(), u.getUsername(), u.getDisplayName(), u.getRole(), u.getOrganization(), u.isEnabled()); }
}
