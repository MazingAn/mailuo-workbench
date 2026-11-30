package mailuo.workbench.bootstrap.wiring;
import mailuo.workbench.ai.conversation.adapter.out.document.ChatDocumentReader;
import org.springframework.context.annotation.*;
@Configuration(proxyBeanMethods=false)
public class ChatAttachmentsConfiguration {
  @Bean ChatDocumentReader conversationAttachments() { return new ChatDocumentReader(); }
}
