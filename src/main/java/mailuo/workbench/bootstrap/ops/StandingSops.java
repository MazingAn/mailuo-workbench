package mailuo.workbench.bootstrap.ops;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.directory.api.DirectoryQuery.StandingSop;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.SopDefinitions;
import mailuo.workbench.platform.workflow.api.Workflows;
import org.springframework.stereotype.Component;

@Component
public final class StandingSops {
  public record Entry(String organizationId, String positionId, String positionName, String sopId,
                      Integer version, String sopName, String inputType, boolean canRun) {}

  private final DirectoryAdminStore directory;
  private final SopDefinitions definitions;
  private final Workflows workflows;
  private final SopRunInputs inputs;
  private final Clock clock;

  public StandingSops(DirectoryAdminStore directory, SopDefinitions definitions,
      Workflows workflows, SopRunInputs inputs, Clock clock) {
    this.directory = directory;
    this.definitions = definitions;
    this.workflows = workflows;
    this.inputs = inputs;
    this.clock = clock;
  }

  public void changeBinding(String positionId, StandingSop binding, boolean bind) {
    if (bind) {
      var definition = definitions.find(binding.sopId(), binding.version())
          .orElseThrow(() -> new IllegalArgumentException("请先发布所选的 SOP 版本"));
      inputs.require(workflows.inputOf(definition));
    }
    directory.changeStandingSop(positionId, binding, bind);
  }

  public List<Entry> forEmployee(Actor actor) {
    if (directory.unavailableForWork(actor.employeeId())) return List.of();
    var entries = new ArrayList<Entry>();
    var cached = new HashMap<StandingSop, Optional<SopDefinition>>();
    for (var appointment : directory.appointmentsAt(actor.employeeId(), clock.instant())) {
      var position = directory.findPosition(appointment.positionId())
          .filter(p -> appointment.organizationId().equals(p.organizationId()));
      if (position.isEmpty()) continue;
      var current = position.get();
      for (String text : current.standingTaskSopIds().stream().sorted().toList()) {
        entries.add(entry(current, text, null, null, null, false));
      }
      for (var binding : current.standingTaskSops()) {
        var definition = cached.computeIfAbsent(binding, ref -> definitions.find(ref.sopId(), ref.version()));
        var input = definition.map(workflows::inputOf);
        entries.add(entry(current, binding.sopId(), binding.version(), definition.map(SopDefinition::name).orElse(null),
            input.map(contract -> contract.id()).orElse(null),
            input.filter(contract -> inputs.canRunAt(contract, actor, current)).isPresent()));
      }
    }
    return List.copyOf(entries);
  }

  private static Entry entry(Position pos, String sopId, Integer version, String name, String inputType, boolean canRun) {
    return new Entry(pos.organizationId(), pos.id(), pos.displayName(), sopId, version, name, inputType, canRun);
  }

  public Optional<SopRunInputs.Admission> currentDefinition(Actor actor, String positionId, StandingSop binding) {
    if (directory.unavailableForWork(actor.employeeId())) return Optional.empty();
    var position = directory.findPosition(positionId).filter(pos -> pos.standingTaskSops().contains(binding));
    if (position.isEmpty()) return Optional.empty();
    boolean appointed = directory.appointmentsAt(actor.employeeId(), clock.instant()).stream().anyMatch(
        a -> a.positionId().equals(positionId) && a.organizationId().equals(position.get().organizationId()));
    if (!appointed) return Optional.empty();
    return definitions.find(binding.sopId(), binding.version())
        .map(sop -> inputs.admit(sop, workflows.inputOf(sop), actor, position.get()));
  }
}
