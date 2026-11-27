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
  public ChatAttachmentsController(Identity identity, ConversationAttachments reader, JsonMapper json) { this.identity = identity; this.reader = reader; this.json = json; }
  public record Metadata(String filename) {}
  @PostMapping(path="/api/v1/agent/attachments/preview", consumes="application/octet-stream")
  public ConversationAttachments.Preview preview(HttpServletRequest request) throws IOException {
    var token = BearerSessionToken.from(request.getHeader("Authorization"));
    identity.currentActor(token);
    var input = new DataInputStream(request.getInputStream());
    int length = input.readInt();
    if (length < 1 || length > 4096) throw new IllegalArgumentException("附件信息无效");
    var metadata = json.readValue(input.readNBytes(length), Metadata.class);
    var result = reader.read(metadata.filename(), input.readNBytes(10 * 1024 * 1024 + 1));
    identity.currentActor(token);
    return result;
  }
}
