package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.business.projects.api.MyProject.Page;
import mailuo.workbench.business.projects.application.MyProjects;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import org.springframework.web.bind.annotation.*;

@RestController
public final class MyProjectsController {
  private final MyProjects projects;
  private final SessionAuthenticator identity;

  public MyProjectsController(MyProjects projects, SessionAuthenticator identity) {
    this.projects = projects;
    this.identity = identity;
  }

  @GetMapping("/api/v1/me/projects")
  public Page mine(HttpServletRequest request, @RequestParam(defaultValue = "") String after,
      @RequestParam(defaultValue = "25") int limit) {
    var actor = identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
    return projects.list(actor, after, limit);
  }
}
