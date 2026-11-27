package mailuo.workbench.business.projects.application;

import java.time.Clock;
import java.util.*;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.domain.ProjectRules;
import mailuo.workbench.business.projects.port.out.ProjectContracts;
import mailuo.workbench.business.projects.port.out.ProjectStore;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.identity.api.*;

public final class Projects implements ProjectReferences {
  private final ProjectStore store;
  private final ProjectTemplates templates;
  private final ResourceAccess access;
  private final DirectoryRoster directory;
  private final CustomerDirectory customers;
  private final ProjectContracts contracts;
  private final Clock clock;

  public Projects(ProjectStore store, ProjectTemplates templates, ResourceAccess access,
      DirectoryRoster directory, CustomerDirectory customers, ProjectContracts contracts, Clock clock) {
    this.store = store; this.templates = templates; this.access = access;
    this.directory = directory; this.customers = customers; this.contracts = contracts; this.clock = clock;
  }

  public Context context(Actor actor) {
    return new Context(directory.allOrganizations().stream()
        .filter(org -> access.permits(actor, "projects.read", org.id(), actor.employeeId()))
        .map(org -> new OrganizationOption(org.id(), org.displayName(),
            access.permits(actor, "projects.manage", org.id(), actor.employeeId())))
        .sorted(Comparator.comparing(OrganizationOption::name)).toList());
  }

  public List<PersonOption> owners(Actor actor, String organizationId, String query) {
    access.require(actor, "projects.manage", organizationId, actor.employeeId());
    var people = new LinkedHashMap<String, PersonOption>();
    directory.findPerson(actor.employeeId()).filter(p -> !directory.unavailableForWork(p.id()))
        .ifPresent(p -> people.put(p.id(), new PersonOption(p.id(), p.displayName())));
    for (var person : directory.workingPeopleIn(organizationId, clock.instant(), query == null ? "" : query)) {
      if (access.permits(actor, "projects.manage", organizationId, person.id()))
        people.put(person.id(), new PersonOption(person.id(), person.displayName()));
    }
    return List.copyOf(people.values());
  }

  public Project requireReadable(Actor actor, String id) {
    var project = store.find(id).orElseThrow(Missing::new);
    if (!access.permits(actor, "projects.read", project.information().organizationId(), project.information().ownerId()))
      throw new Missing();
    return project;
  }

  @Override public Scope requireReadableScope(Actor actor, String id) {
    var project = requireReadable(actor, id);
    return new Scope(project.id(), project.information().organizationId(), project.information().ownerId(), project.template());
  }

  public View view(Actor actor, String id) {
    var project = requireReadable(actor, id);
    // Confirmed IDs are filtered again. Project access never discloses a revoked contract reference.
    var visible = project.contracts().stream().filter(link -> {
      try { contracts.requireReadable(actor, link.contractId()); return true; }
      catch (Missing | AccessDenied unavailable) { return false; }
    }).toList();
    var safe = new Project(project.id(), project.version(), project.information(), project.template(),
        visible, project.createdBy(), project.createdAt(), project.updatedAt());
    return new View(safe, ProjectRules.validate(project.information(), project.template()));
  }

  public Page list(Actor actor, String organizationId, int offset, int limit) {
    if (offset < 0 || offset > 1000000 || limit < 1 || limit > 100) throw new IllegalArgumentException("项目分页无效");
    var scanned = store.page(organizationId, offset, limit);
    var readable = scanned.stream()
        .filter(p -> access.permits(actor, "projects.read", p.information().organizationId(), p.information().ownerId()));
    var items = readable.map(p -> new Summary(p.id(), p.version(), p.information().name(),
        p.information().organizationId(), p.information().ownerId(), p.template().id(),
        p.information().status(), p.updatedAt())).toList();
    return new Page(items, offset + scanned.size(), scanned.size() == limit);
  }

  /** Bounded reverse references; the caller receives only projects they can currently read. */
  public List<String> relatedIds(Actor actor, String customerId, String contractId, int limit) {
    if (limit < 1 || limit > 5 || customerId == null && contractId == null)
      throw new IllegalArgumentException("关联项目查询无效");
    var result = new ArrayList<String>();
    for (int offset = 0; result.size() < limit; offset += 100) {
      var page = store.related(customerId, contractId, offset, 100);
      for (var project : page) {
        if (access.permits(actor, "projects.read", project.information().organizationId(), project.information().ownerId()))
          result.add(project.id());
        if (result.size() == limit) break;
      }
      if (page.size() < 100) break;
    }
    return List.copyOf(result);
  }

  public View save(Actor actor, String id, Input input) {
    if (id == null || !id.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
      throw new IllegalArgumentException("项目标识须为 UUID");
    var existing = store.find(id);
    if (existing.isPresent()) {
      requireReadable(actor, id);
      manage(actor, existing.get());
      var old = existing.get();
      if (input.version() == 0 && old.createdBy().equals(actor.employeeId())
          && old.version() == 1 && old.information().equals(input)) return view(actor, id);
      if (input.version() != old.version()) throw new IllegalStateException("项目已有更新，请重新读取");
      if (!Objects.equals(input.organizationId(), old.information().organizationId()))
        throw new IllegalArgumentException("项目归属部门通过专门的移交用例变更");
      if (!old.template().id().equals(input.templateId()) || old.template().version() != input.templateVersion())
        throw new IllegalArgumentException("已有项目固定使用建档时的模板版本");
    }
    access.require(actor, "projects.manage", input.organizationId(), input.ownerId());
    access.require(actor, "projects.read", input.organizationId(), input.ownerId());
    directory.findOrganization(input.organizationId()).orElseThrow(() -> new IllegalArgumentException("项目归属部门不存在"));
    if (directory.findPerson(input.ownerId()).isEmpty() || directory.unavailableForWork(input.ownerId()))
      throw new IllegalArgumentException("请选择有效的项目负责人");
    if (input.customerId() != null) customers.requireReadable(actor, input.customerId());
    if(existing.isPresent()&&input.customerId()!=null&&!Objects.equals(input.customerId(),existing.get().information().customerId()))
      for(var link:existing.get().contracts())if(!contracts.requireReadable(actor,link.contractId()).customerId().equals(input.customerId()))
        throw new IllegalArgumentException("新客户与已确认关联合同的客户不一致，请先核对合同关系");
    var template = existing.map(Project::template).orElseGet(() -> templates.require(input.templateId(), input.templateVersion()));
    ProjectRules.validate(input, template);
    var now = clock.instant();
    if (existing.isEmpty() && input.version() != 0) throw new IllegalStateException("项目尚未创建");
    var project = new Project(id, input.version() + 1, input, template, existing.map(Project::contracts).orElse(List.of()),
        existing.map(Project::createdBy).orElse(actor.employeeId()), existing.map(Project::createdAt).orElse(now), now);
    boolean saved = existing.isEmpty() ? store.insert(project) : store.replace(project, input.version());
    if (!saved) {
      var concurrent = requireReadable(actor, id);
      if (input.version() == 0 && concurrent.version() == 1 && concurrent.createdBy().equals(actor.employeeId())
          && concurrent.information().equals(input)) return view(actor, id);
      throw new IllegalStateException("项目已有更新，请重新读取");
    }
    return view(actor, id);
  }

  public CandidatePage candidates(Actor actor, String id, int offset) {
    var project = requireReadable(actor, id);
    if (offset < 0 || offset > 1000000) throw new IllegalArgumentException("合同分页无效");
    var result = new ArrayList<Candidate>();
    var scanned = contracts.page(actor, offset, 50);
    for (var contract : scanned) {
      var reasons = new ArrayList<String>();
      int score = 0;
      if (contract.customerId().equals(project.information().customerId())) { score += 50; reasons.add("客户编号一致"); }
      var reference = project.information().values().get("contractNumber");
      if (reference != null && reference.strip().equalsIgnoreCase(contract.number())) { score += 80; reasons.add("录入的合同编号一致"); }
      String name = normalize(project.information().name()), title = normalize(contract.title());
      if (name.length() >= 4 && title.length() >= 4 && (name.contains(title) || title.contains(name))) {
        score += 20; reasons.add("项目名称与合同标题相近");
      }
      if (score > 0) result.add(new Candidate(contract.id(), contract.number(), contract.title(), contract.customerId(),
          contract.revision(), score, List.copyOf(reasons)));
    }
    result.sort(Comparator.comparingInt(Candidate::score).reversed().thenComparing(Candidate::contractId));
    return new CandidatePage(List.copyOf(result), offset + scanned.size(), scanned.size() == 50);
  }

  public View confirmContract(Actor actor, String id, String contractId, Confirm input) {
    var project = requireReadable(actor, id); manage(actor, project);
    if (!input.confirmed()) throw new IllegalArgumentException("请人工确认项目与合同的对应关系");
    var contract = contracts.requireReadable(actor, contractId);
    if (contract.revision() != input.contractRevision()) throw new IllegalStateException("合同版本已变化，请重新核对");
    var link = new ContractLink(contractId, contract.revision(), ProjectRules.text(input.role(), 80),
        input.note() == null ? null : ProjectRules.text(input.note(), 1000), actor.employeeId(), clock.instant());
    var links = new ArrayList<>(project.contracts());
    links.removeIf(item -> item.contractId().equals(contractId));
    if (links.size() >= 100) throw new IllegalArgumentException("项目关联合同最多 100 份");
    links.add(link);
    replaceLinks(project, input.version(), links);
    return view(actor, id);
  }

  public View unlinkContract(Actor actor, String id, String contractId, long version) {
    var project = requireReadable(actor, id); manage(actor, project);
    replaceLinks(project, version, project.contracts().stream().filter(c -> !c.contractId().equals(contractId)).toList());
    return view(actor, id);
  }

  private void replaceLinks(Project project, long expected, List<ContractLink> links) {
    if (project.version() != expected) throw new IllegalStateException("项目已有更新，请重新读取");
    if (!store.replace(new Project(project.id(), expected + 1, project.information(), project.template(),
        links, project.createdBy(), project.createdAt(), clock.instant()), expected))
      throw new IllegalStateException("项目已有更新，请重新读取");
  }
  private void manage(Actor actor, Project project) {
    access.require(actor, "projects.manage", project.information().organizationId(), project.information().ownerId());
  }
  private static String normalize(String value) { return value.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{P}]", ""); }
}
