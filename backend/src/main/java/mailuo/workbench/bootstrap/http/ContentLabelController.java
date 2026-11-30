package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.application.ContentLabelAccess;
import mailuo.workbench.platform.identity.domain.ContentLabelGrant;
import mailuo.workbench.platform.identity.domain.ContentLabelGrant.SubjectType;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public final class ContentLabelController {
  public record Label(ContentLabel id, String groupName, String displayName) {}
  public record Replace(Long version, Set<ContentLabel> labels) {}
  private static final List<Label> CATALOG = Arrays.stream(ContentLabel.values())
      .map(label -> new Label(label, label.groupName(), label.displayName())).toList();

  private final Identity identity;
  private final ContentLabelAccess labels;
  private final WorkstationDirectoryWriter writer;

  public ContentLabelController(Identity identity, ContentLabelAccess labels, WorkstationDirectoryWriter writer) {
    this.identity = identity;
    this.labels = labels;
    this.writer = writer;
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @GetMapping("/content-labels")
  public List<Label> catalog(HttpServletRequest request) {
    actor(request);
    return CATALOG;
  }

  @GetMapping("/me/content-labels")
  public Set<ContentLabel> effective(HttpServletRequest request) {
    return labels.effective(actor(request));
  }

  @GetMapping("/admin/content-labels")
  public ContentLabelGrant assignment(@RequestParam SubjectType subjectType,
                                      @RequestParam String subjectId, HttpServletRequest request) {
    return labels.assignment(actor(request), subjectType, subjectId);
  }

  @PutMapping("/admin/content-labels")
  public ContentLabelGrant replace(@RequestParam SubjectType subjectType, @RequestParam String subjectId,
                                   @RequestBody Replace body, HttpServletRequest request) {
    return writer.call(() -> {
      var actor = actor(request);
      if (body.version() == null) throw new IllegalArgumentException("请提交当前授权版本");
      return labels.replace(actor, new ContentLabelGrant(subjectType, subjectId, body.version(), body.labels()));
    });
  }
}
