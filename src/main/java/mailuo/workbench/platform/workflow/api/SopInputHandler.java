package mailuo.workbench.platform.workflow.api;

import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 一个可从工作台发起的首步契约。处理器由所属模块注册，目标记录仍由领域服务复核。 */
public sealed interface SopInputHandler<I> {
  /** 标记模块中的入口实现，工作站启动时只扫描此标记。也可用模块自己的 @Bean 提供。 */
  @Target(ElementType.TYPE)
  @Retention(RetentionPolicy.RUNTIME)
  @interface Entry {}

  WorkUnit.Contract<I> contract();
  String requestKey(I input);
  /** 只有业务对象编号、没有独立请求键的表单，可以修正首次未通过校验的输入。 */
  default boolean usesBusinessIdentity() { return false; }
  default Object fingerprintInput(I input) { return input; }

  boolean canRunDirect(Actor actor);
  boolean canRunAt(Actor actor, Position position);

  /** position 来自当前任职与 SOP 绑定，直接运行时为空。 */
  default void requireTarget(Actor actor, Position position, I input) {}

  non-sealed interface Json<I> extends SopInputHandler<I> {
    default I decode(JsonNode body, JsonMapper mapper) {
      return mapper.treeToValue(body, contract().type());
    }
  }

  record Upload(String requestKey, String fileName, InputStream bytes, List<String> labels) {}

  non-sealed interface File<I> extends SopInputHandler<I> {
    I decode(Upload upload) throws IOException;
  }
}
