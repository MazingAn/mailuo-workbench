package mailuo.workbench.platform.identity.adapter.in.http;

import java.util.Arrays;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import mailuo.workbench.platform.identity.application.SessionAuthenticator.EmployeeProfile;
import mailuo.workbench.platform.identity.application.SessionAuthenticator.IssuedSession;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class EmployeeSessionController {
  public record LoginRequest(String username, char[] password) {}

  private final SessionAuthenticator authenticator;

  public EmployeeSessionController(SessionAuthenticator authenticator) {
    this.authenticator = authenticator;
  }

  @PostMapping(path = "/api/v1/auth/login", consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<IssuedSession> login(
      @RequestBody LoginRequest credentials, jakarta.servlet.http.HttpServletRequest request) {
    char[] password = credentials.password();
    try {
      IssuedSession session = authenticator.login(credentials.username(), password);
      request.setAttribute(
          "authenticated.actor", authenticator.currentActor(session.accessToken()).employeeId());
      return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(session);
    } finally {
      if (password != null) {
        Arrays.fill(password, '\0');
      }
    }
  }

  @GetMapping({"/me", "/api/v1/me"})
  public ResponseEntity<EmployeeProfile> me(
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
    var employee = authenticator.currentProfile(BearerSessionToken.from(authorization));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(employee);
  }

  @PostMapping("/api/v1/auth/logout")
  public ResponseEntity<Void> logout(
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
    authenticator.logout(BearerSessionToken.from(authorization));
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }
}
