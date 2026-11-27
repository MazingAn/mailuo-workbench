package mailuo.workbench.ai.transcription.port.out;

import mailuo.workbench.platform.identity.api.Actor;

/** 只做语音文字纠正，不开放工具、业务写入或模型自选路由。 */
@FunctionalInterface
public interface SpeechTextModel {
  record Completion(String text,String model) {}
  Completion complete(Actor actor,String instruction,String original,String context);
}
