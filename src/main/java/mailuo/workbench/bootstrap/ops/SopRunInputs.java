package mailuo.workbench.bootstrap.ops;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.workflow.api.SopInputHandler;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit.Contract;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public final class SopRunInputs {
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private final Map<String, SopInputHandler<?>> handlers;

  public SopRunInputs(List<SopInputHandler<?>> entries) {
    var registered = new HashMap<String, SopInputHandler<?>>();
    for (var handler : entries) {
      var contract = handler.contract();
      var previous = registered.putIfAbsent(contract.id(), handler);
      if (previous != null) throw new IllegalStateException("SOP 首步输入契约重复登记：" + contract.id()
          + " (" + previous.contract().type().getName() + ", " + contract.type().getName() + ")");
    }
    handlers = Map.copyOf(registered);
  }

  public SopInputHandler<?> require(Contract<?> contract) {
    var handler = handlers.get(contract.id());
    if (handler == null || !handler.contract().equals(contract))
      throw new IllegalArgumentException("SOP 首步输入契约没有对应的运行入口：" + contract.id()
          + " (" + contract.type().getName() + ")");
    return handler;
  }

  public boolean canRunAt(Contract<?> contract, Actor actor, Position position) {
    var handler = handlers.get(contract.id());
    return handler != null && handler.contract().equals(contract) && handler.canRunAt(actor, position);
  }

  public Admission admit(SopDefinition definition, Contract<?> contract, Actor actor, Position position) {
    var handler = require(contract);
    boolean allowed = position == null ? handler.canRunDirect(actor) : handler.canRunAt(actor, position);
    if (!allowed) throw new AccessDenied();
    return new Admission(definition, actor, position, handler);
  }

  public String requestKey(Contract<?> contract, Object input) { return key(require(contract), input); }
  public boolean usesBusinessIdentity(Contract<?> contract) { return require(contract).usesBusinessIdentity(); }
  public Object fingerprintInput(Contract<?> contract, Object input) { return fingerprint(require(contract), input); }

  private static <I> String key(SopInputHandler<I> handler, Object input) {
    return handler.requestKey(handler.contract().type().cast(input));
  }

  private static <I> Object fingerprint(SopInputHandler<I> handler, Object input) {
    return handler.fingerprintInput(handler.contract().type().cast(input));
  }

  public record Admission(SopDefinition definition, Actor actor, Position position, SopInputHandler<?> handler) {
    public String organizationId() { return position == null ? null : position.organizationId(); }

    public Object readJson(JsonNode body) {
      if (!(handler instanceof SopInputHandler.Json<?> reader)) throw new IllegalArgumentException("此流程需要文件输入");
      try {
        return readJson(reader, body);
      } catch (JacksonException invalid) {
        throw new IllegalArgumentException("请检查此工作单元的字段类型和必填项", invalid);
      }
    }

    private <I> I readJson(SopInputHandler.Json<I> reader, JsonNode body) {
      return checked(reader, reader.decode(body, JSON));
    }

    public Object readFile(SopInputHandler.Upload upload) throws IOException {
      if (!(handler instanceof SopInputHandler.File<?> reader)) throw new IllegalArgumentException("此流程需要 JSON 输入");
      return readFile(reader, upload);
    }

    private <I> I readFile(SopInputHandler.File<I> reader, SopInputHandler.Upload upload) throws IOException {
      return checked(reader, reader.decode(upload));
    }

    private <I> I checked(SopInputHandler<I> reader, I input) {
      if (input == null) throw new IllegalArgumentException("请提供工作单元的输入");
      reader.requireTarget(actor, position, input);
      return input;
    }
  }
}
