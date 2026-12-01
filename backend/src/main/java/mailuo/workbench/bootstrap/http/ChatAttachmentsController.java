package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.io.*;
import mailuo.workbench.ai.conversation.api.ConversationAttachments;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@RestController
public final class ChatAttachmentsController {
  private final Identity identity;
  private final ConversationAttachments reader;
  private final JsonMapper json;
  private final mailuo.workbench.business.knowledge.port.out.ProjectMaterialText projectReader;
  public ChatAttachmentsController(Identity identity, ConversationAttachments reader, JsonMapper json, mailuo.workbench.business.knowledge.port.out.ProjectMaterialText projectReader) { this.projectReader=projectReader; this.identity = identity; this.reader = reader; this.json = json; }
  public record Metadata(String filename) {}
  @PostMapping(path={"/api/v1/agent/attachments/preview","/api/v1/projects/intake/preview"}, consumes="application/octet-stream")
  public ConversationAttachments.Preview preview(HttpServletRequest request) throws IOException {
    var token = BearerSessionToken.from(request.getHeader("Authorization"));
    boolean project=request.getServletPath().endsWith("/projects/intake/preview");
    var actor=identity.currentActor(token);
    if (project && !actor.hasPermission("projects.read")) throw new mailuo.workbench.platform.identity.api.AccessDenied();
    var input = new DataInputStream(request.getInputStream());
    int length = input.readInt();
    if (length < 1 || length > 4096) throw new IllegalArgumentException("附件信息无效");
    var metadata = json.readValue(input.readNBytes(length), Metadata.class);
    if (project) {
      var name=metadata.filename();
      if (name==null || name.isBlank() || name.length()>240 || name.contains("/") || name.contains("\\"))
        throw new IllegalArgumentException("资料文件名无效");
      int limit=20*1024*1024;
      var bytes=input.readNBytes(limit+1);
      if(bytes.length==0 || bytes.length>limit) throw new IllegalArgumentException("资料须在 20 MB 以内");
      var result=projectReader.read(name,bytes);
      if (!identity.currentActor(token).hasPermission("projects.read")) throw new mailuo.workbench.platform.identity.api.AccessDenied();
      if (result.text().isBlank()) throw new IllegalArgumentException("未提取到可靠正文，可保留原件并口述补充");
      return new ConversationAttachments.Preview(name,result.text(),result.note()!=null);
    }
    var result = reader.read(metadata.filename(), input.readNBytes(10 * 1024 * 1024 + 1));
    identity.currentActor(token);
    return result;
  }
}
