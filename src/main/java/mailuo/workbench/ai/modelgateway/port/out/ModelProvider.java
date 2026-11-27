package mailuo.workbench.ai.modelgateway.port.out;

import java.io.IOException;
import java.util.List;
import mailuo.workbench.ai.modelgateway.domain.ModelCatalog;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import tools.jackson.databind.JsonNode;

/** 供应商目录和传输端口；授权、额度及调用记录由应用用例裁决。 */
public interface ModelProvider {
  record Model(String id, String name, int maxOutput) {}
  List<Model> list(ModelCatalog.Provider provider, String key);
  JsonNode complete(ModelRoute route, JsonNode payload) throws IOException, InterruptedException;
  default JsonNode stream(ModelRoute route,JsonNode payload,java.util.function.Consumer<JsonNode> frames)throws IOException,InterruptedException {
    var result=complete(route,payload);
    var json=tools.jackson.databind.json.JsonMapper.builder().build();var chunk=json.createObjectNode();
    chunk.putArray("choices").addObject().put("index",0).set("delta",result.path("choices").path(0).path("message"));frames.accept(chunk);
    return result;
  }
}
