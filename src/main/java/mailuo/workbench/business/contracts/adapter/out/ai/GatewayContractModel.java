package mailuo.workbench.business.contracts.adapter.out.ai;

import java.util.Optional;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.business.contracts.port.out.ContractModel;
import mailuo.workbench.platform.identity.api.Actor;

public final class GatewayContractModel implements ContractModel {
  private final ModelExecution gateway;

  public GatewayContractModel(ModelExecution gateway) {
    this.gateway = gateway;
  }

  @Override public Route route(Actor actor) {
    var model = gateway.defaultModel(actor);
    return new Route(model.id(), model.name());
  }

  @Override public String complete(Actor actor, Route route, String system, String input) {
    return gateway.extract(actor, new ModelExecution.DefaultModel(route.id(), route.name()), system, input,
        mailuo.workbench.ai.modelgateway.api.ModelAccounting.PersonalWork.CONTRACT);
  }

  @Override public DesktopConnection desktop(Actor actor, boolean extraction) {
    var model = gateway.desktopModel(actor, extraction);
    return new DesktopConnection(model.routeId(), model.version(), model.model(), model.endpoint(), model.apiKey(), model.options());
  }

  @Override public Optional<Route> visionRoute(Actor actor) {
    return gateway.documentVisionModel(actor).map(model -> new Route(model.id(), model.name()));
  }

  @Override public String transcribe(Actor actor, Route route, String system, String input, byte[] image) {
    return gateway.transcribeDocumentPage(actor, new ModelExecution.DefaultModel(route.id(), route.name()), system, input, image);
  }
}
