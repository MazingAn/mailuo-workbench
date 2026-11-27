package mailuo.workbench.ai.conversation.api;

/** 附件只形成对话参考文本，不写入合同或发布项目知识。 */
public interface ConversationAttachments {
  record Preview(String filename, String text, boolean truncated) {}
  Preview read(String filename, byte[] bytes);
}
