package mailuo.workbench.business.projects.application;

import java.util.*;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.projects.api.ContractProjectAction.*;
import mailuo.workbench.business.projects.api.ProjectFile.Confirm;
import mailuo.workbench.business.projects.api.ProjectFile.ContractLink;
import mailuo.workbench.business.projects.api.ProjectFile.Input;
import mailuo.workbench.business.projects.api.ProjectFile.Project;
import mailuo.workbench.business.projects.api.ProjectFile.Status;
import mailuo.workbench.business.projects.api.ProjectReferences.Missing;
import mailuo.workbench.business.projects.port.out.ProjectContracts;
import mailuo.workbench.business.projects.port.out.ProjectContracts.Contract;
import mailuo.workbench.business.projects.port.out.ProjectStore;
import mailuo.workbench.business.projects.port.out.ProjectStore.Applied;
import mailuo.workbench.business.projects.port.out.ProjectStore.Confirmation;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;

/** Contract and project authorities are checked again when the employee confirms a conversation action. */
public final class ContractProjectActions {
  private final Projects projects;
  private final ProjectStore store;
  private final ProjectContracts contracts;
  private final DirectoryRoster directory;
  private final CustomerDirectory customers;
  private final ProjectTemplates templates;

  public ContractProjectActions(Projects projects, ProjectStore store, ProjectContracts contracts,
      DirectoryRoster directory, CustomerDirectory customers, ProjectTemplates templates) {
    this.projects = projects;
    this.store = store;
    this.contracts = contracts;
    this.directory = directory;
    this.customers = customers;
    this.templates = templates;
  }

  public Options options(Actor actor, String contractId, String conversationId, String turnId) {
    var contract = contracts.forConversation(actor, contractId);
    var applied = store.confirmation(key(actor, conversationId, turnId));
    var receipt = applied.map(saved -> receipt(actor, contractId, saved)).orElse(null);
    var owner = directory.findPerson(actor.employeeId());
    String customerName = null;
    if (contract.customerId() != null) {
      try { customerName = customers.requireReadable(actor, contract.customerId()).name(); }
      catch (AccessDenied | CustomerDirectory.Missing hidden) { /* Link choices still use project authority. */ }
    }
    var candidates = receipt == null ? candidates(actor, contract) : List.<Candidate>of();
    var createAllowed = receipt == null && candidates.isEmpty() && (contract.customerId() == null || customerName != null)
        && owner.isPresent() && !directory.unavailableForWork(actor.employeeId());
    var organizations = createAllowed ? projects.context(actor).organizations().stream()
        .filter(org -> org.canManage()).map(org -> new Organization(org.id(), org.name())).toList() : List.<Organization>of();
    var title = contract.title();
    var suggestedName = title.length() > 200 ? title.substring(0, 200) : title;
    return new Options(contractId, title, contract.number(), contract.revision(),
        candidates, organizations, suggestedName, customerName,
        owner.map(person -> person.displayName()).orElse(actor.employeeId()), templates.require("general", 1).name(), receipt);
  }

  private record Match(Project project, List<String> reasons, int score, ContractLink existingLink) {}

  private static Optional<Match> match(Project project, Contract contract) {
    var link = project.contracts().stream().filter(item -> contract.id().equals(item.contractId())
        && item.confirmedAt() != null && item.confirmedBy() != null && !item.confirmedBy().isBlank()).findFirst().orElse(null);
    var customer = project.information().customerId();
    if (link == null && customer != null && !customer.equals(contract.customerId())) return Optional.empty();
    var evidence = Projects.match(project, contract);
    if (link == null && evidence.score() == 0) return Optional.empty();
    var reasons = new ArrayList<String>();
    if (link != null) reasons.add("已确认关联此合同");
    reasons.addAll(evidence.reasons());
    return Optional.of(new Match(project, List.copyOf(reasons), (link == null ? 0 : 200) + evidence.score(), link));
  }

  private List<Match> matches(Actor actor, Contract contract, int limit) {
    var matches = new ArrayList<Match>();
    String cursor = "";
    while (true) {
      var page = store.potentialForContract(contract.customerId(), contract.id(), cursor, 100);
      for (var project : page) {
        if (projects.canRead(actor, project)) match(project, contract).ifPresent(matches::add);
        if (matches.size() == limit) return matches;
      }
      if (page.size() < 100) break;
      cursor = page.getLast().id();
    }
    return matches;
  }

  private List<Candidate> candidates(Actor actor, Contract contract) {
    var matches = matches(actor, contract, Integer.MAX_VALUE);
    matches.sort(Comparator.comparingInt(Match::score).reversed().thenComparing(m -> m.project().id()));
    var orgs = directory.organizationNames(matches.stream().map(m -> m.project().information().organizationId()).distinct().toList());
    var owners = directory.personNames(matches.stream().map(m -> m.project().information().ownerId()).distinct().toList());
    return matches.stream().map(m -> {
      var project = m.project();
      var info = project.information();
      return new Candidate(project.id(), info.name(), project.version(), orgs.getOrDefault(info.organizationId(), info.organizationId()),
          owners.getOrDefault(info.ownerId(), info.ownerId()), m.reasons(), m.existingLink() != null, projects.canManage(actor, project));
    }).toList();
  }

  public Receipt confirm(Actor actor, String contractId, String conversationId, String turnId, Choice choice) {
    var contract = contracts.forConversation(actor, contractId);
    var key = key(actor, conversationId, turnId);
    var applied = store.confirmation(key);
    if (applied.isPresent()) return replay(actor, contractId, choice, applied.get());
    if (contract.revision() != choice.contractRevision()) throw new IllegalStateException("合同版本已变化，请重新核对");
    var freshLink = projects.confirmedLink(actor, contract, new Confirm(0, contract.revision(), "项目合同", null, true));
    Project result;
    ContractLink link = freshLink;
    if (choice.mode() == Mode.CREATE) {
      if (!matches(actor, contract, 1).isEmpty())
        return store.confirmation(key).map(saved -> replay(actor, contractId, choice, saved))
            .orElseThrow(() -> new IllegalStateException("已有候选项目，请刷新并选择对应项目"));
      var input = new Input(0, choice.projectName(), choice.organizationId(), actor.employeeId(), contract.customerId(),
          "general", 1, Status.DRAFT, Map.of("contractNumber", contract.number()), Map.of(), List.of());
      result = projects.prepareSave(actor, UUID.randomUUID().toString(), input, Optional.empty(), List.of(link));
    } else {
      var project = projects.requireReadable(actor, choice.projectId());
      projects.manage(actor, project);
      var candidate = match(project, contract).orElseThrow(() -> new IllegalArgumentException("该项目不是此合同的候选，请重新选择"));
      if (candidate.existingLink() != null) {
        link = candidate.existingLink();
        result = projects.withLinks(project, choice.projectVersion(), project.contracts());
      } else {
        result = projects.withLink(project, link, choice.projectVersion());
      }
    }
    var action = new Confirmation(key, choice, link);
    long expected = choice.mode() == Mode.CREATE ? 0 : choice.projectVersion();
    if (store.saveConfirmed(result, expected, action))
      return new Receipt(contractId, result.id(), result.information().name(), choice.mode());
    return store.confirmation(key).map(saved -> replay(actor, contractId, choice, saved))
        .orElseThrow(() -> new IllegalStateException("项目已有更新，请重新核对"));
  }

  private Receipt replay(Actor actor, String contractId, Choice choice, Applied saved) {
    var receipt = receipt(actor, contractId, saved);
    if (!saved.confirmation().choice().equals(choice))
      throw new IllegalStateException("该轮次已确认其他项目办理内容");
    return receipt;
  }

  private Receipt receipt(Actor actor, String contractId, Applied saved) {
    var project = projects.requireReadable(actor, saved.project().id());
    var link = saved.confirmation().link();
    if (!link.contractId().equals(contractId) || !project.contracts().contains(link))
      throw new IllegalStateException("原确认的合同关联已变更，请重新办理");
    return new Receipt(contractId, project.id(), project.information().name(), saved.confirmation().choice().mode());
  }

  /** A progress follow-up uses the selected project only while that exact confirmed link still exists. */
  public Optional<String> confirmedProject(Actor actor, String contractId, String conversationId, String turnId) {
    if (!contracts.readableForConversation(actor, contractId)) return Optional.empty();
    var applied = store.confirmation(key(actor, conversationId, turnId));
    if (applied.isEmpty()) return Optional.empty();
    var link = applied.get().confirmation().link();
    if (!contractId.equals(link.contractId())) return Optional.empty();
    try {
      var project = projects.requireReadable(actor, applied.get().project().id());
      return project.contracts().contains(link) ? Optional.of(project.id()) : Optional.empty();
    } catch (Missing | AccessDenied hidden) { return Optional.empty(); }
  }

  private static String key(Actor actor, String conversationId, String turnId) {
    return actor.employeeId().length() + ":" + actor.employeeId() + "/" + UUID.fromString(conversationId) + "/" + UUID.fromString(turnId);
  }
}
