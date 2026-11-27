package mailuo.workbench.ai.transcription.api;

/** 本次朗读采用的公司声线快照；会话类型不能改变音色。 */
public record SpeechVoice(String id, String speaker, String label, String instruction, long version) {}
