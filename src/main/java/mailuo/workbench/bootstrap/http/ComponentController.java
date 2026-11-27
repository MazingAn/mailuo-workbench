package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.workflow.api.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1")
public final class ComponentController {
  public record Capability(String id, String name, String domain, String input, String output,
      String humanCheck, String exceptionRoute, String skill, String foundation, String needed, String status) {}
  public record Composition(String name, String inputType, String outputType, List<SopDefinition.Step> steps, String capabilityId) {}

  private final Identity identity;
  private final ResourceAccess access;
  private final ComponentDefinitions definitions;
  private final Workflows workflows;
  private final List<Capability> catalog;

  public ComponentController(Identity identity, ResourceAccess access, ComponentDefinitions definitions,
                             Workflows workflows) throws IOException {
    this.identity = identity;
    this.access = access;
    this.definitions = definitions;
    this.workflows = workflows;
    try (var in = Objects.requireNonNull(getClass().getResourceAsStream("/workflow/component-catalog.json"))) {
      this.catalog = List.of(JsonMapper.builder().build().readValue(in, Capability[].class));
    }
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @GetMapping("/component-catalog")
  public List<Capability> catalog(HttpServletRequest request) {
    actor(request);
    return catalog;
  }

  @GetMapping("/components")
  public List<ComponentDefinition> components(HttpServletRequest request) {
    actor(request);
    return definitions.all();
  }

  @PutMapping("/components/{id}/versions/{version}")
  public ComponentDefinition publish(@PathVariable String id, @PathVariable int version,
                                     @RequestBody Composition body, HttpServletRequest request) {
    access.require(actor(request), "components.manage", null, null);
    String capability = body.capabilityId();
    if (capability != null && catalog.stream().noneMatch(c -> c.id().equals(capability)))
      throw new IllegalArgumentException("关联的能力编号不在目录中");
    var component = new ComponentDefinition(id, version, body.name(), body.inputType(), body.outputType(), body.steps(), capability);
    workflows.validate(component);
    definitions.register(component);
    return component;
  }
}
