package mailuo.workbench.bootstrap.ops;

import java.time.Clock;
import java.util.*;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.business.crm.api.MarketPositions;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.directory.application.DirectoryAccess;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.directory.port.out.PositionWorkbenchStore;
import mailuo.workbench.platform.directory.port.out.PositionWorkbenchStore.Configuration;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import org.springframework.stereotype.Service;

/** 组合现有业务组件；业务资料、写入和授权仍由各业务接口裁决。 */
@Service
public final class PositionWorkbenches {
  public record Card(String id, String label, String description, String route, Map<String,String> query) {}
  public record Template(String id, String label, List<String> componentIds) {}
  public record EditView(String positionId, String positionName, Configuration configuration,
      List<Template> templates, List<Card> components) {}
  public record Board(String positionId, String positionName, String departmentName, String templateName,
      boolean configured, List<Card> components, List<Card> employeeTools) {}

  private static Card card(String id, String label, String description, String route, String... params) {
    var query = new LinkedHashMap<String,String>();
    for (int i = 0; i < params.length; i += 2) query.put(params[i], params[i + 1]);
    return new Card(id, label, description, route, Map.copyOf(query));
  }
  // These personal views derive their scope from the signed-in employee at the target service.
  // They are independent of a position template, including previously saved configurations.
  private static final List<Card> EMPLOYEE_TOOLS = List.of(
      card("my-meetings", "我的会议", "回顾参会记录和会议待办", "meetings"),
      card("my-projects", "我的项目", "查看我参与的项目、角色和进度", "my-projects"),
      card("my-approvals", "办公与审批", "发起申请、查进度和处理待审事项", "my-approvals"),
      card("my-model-usage", "个人模型用量", "查看最近 30 天的个人使用记录", "my-model-usage"),
      card("my-work-records", "我的工作记录", "登记工时、目标和成长，整理周报", "my-work-records"));

  private static final List<Card> CARDS = List.of(
      card("tasks", "我的待办", "查看和处理分派给我的任务。", "my-tasks"),
      card("directory", "工作通讯录", "查询同事、岗位和部门负责人。", "workplace-directory"),
      card("customers", "客户管理", "查询客户档案与业务关系。", "crm-customers"),
      card("interviews", "客户访谈", "登记沟通结果，确认联系人和跟进待办。", "crm-interviews"),
      card("follow-ups", "客户跟进", "跟进本人负责或协作的客户，记录沟通结果与下一步。", "market-follow-ups"),
      card("contracts", "合同台账", "查阅权限范围内的合同和履约记录。", "contract-intake", "view","ledger", "scope","list"),
      card("contract-follow-up", "合同跟进", "选择合同，打开履约跟进查看计划和实际进度。", "contract-intake",
          "view","ledger", "scope","list", "activity","follow-up"),
      card("projects", "项目管理", "查阅项目进度、合同与相关资料。", "projects"),
      card("project-intake", "从资料新建项目", "上传立项资料或口述需求，建立项目并归档原件。", "project-new"),
      card("bank-import", "导入银行流水", "预览收支明细，核对后确认入账。", "finance-funds", "action", "import"),
      card("funds", "银行流水与核销", "登记或导入银行流水，办理收付核销。", "finance-funds"),
      card("balances", "发票核销进度", "核对发票已核销和待核销金额。", "finance-funds", "tab","invoices"),
      card("invoices", "发票台账", "查看销售和采购发票。", "invoices"),
      card("workflow-design", "研发流程设计", "梳理需求、设计流程、运行仿真并拆解任务。", "projects",
          "rdRole","architect", "step","design", "designTool","workflow"),
      card("domain-development", "领域流程与开发任务", "按领域流程查看前端开发、后端实现与接口测试任务。", "projects",
          "rdRole","developer", "step","design", "designTool","domain"));
  private static final List<Template> TEMPLATES = List.of(
      template("basic","基础工作台"), template("sales","市场销售","interviews","follow-ups","customers","contract-follow-up","contracts","project-intake","projects"),
      template("finance","财务","funds","bank-import","balances","invoices","contract-follow-up"), template("architect","架构师","workflow-design","project-intake","projects"),
      template("developer","程序员","domain-development","project-intake","projects"),
      template("real-estate","地产业务","customers","interviews","contracts","projects","contract-follow-up"));

  private final DirectoryAdminStore directory;
  private final PositionWorkbenchStore store;
  private final ResourceAccess access;
  private final CrmPositionAccess crm;
  private final MarketPositions market;
  private final ContractManagement contracts;
  private final Clock clock;

  public PositionWorkbenches(DirectoryAdminStore directory, PositionWorkbenchStore store, ResourceAccess access,
      CrmPositionAccess crm, MarketPositions market, ContractManagement contracts, Clock clock) {
    this.directory = directory; this.store = store; this.access = access;
    this.crm = crm; this.market = market; this.contracts = contracts; this.clock = clock;
  }

  private static Template template(String id, String label, String... specialized) {
    var ids = new ArrayList<>(List.of(specialized));
    ids.add("tasks"); ids.add("directory");
    return new Template(id, label, List.copyOf(ids));
  }
  private static Template template(String id) {
    return TEMPLATES.stream().filter(t -> t.id().equals(id)).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("工作台模板不存在"));
  }

  // 仅按目录中明确的岗位名称提供初始模板；管理员保存后始终按岗位编号读取。
  private static Configuration defaults(String title) {
    String id = switch (title) {
      case "销售", "市场销售", "销售经理", "销售专员", "市场经理", "市场专员", "商务专员" -> "sales";
      case "财务", "财务专员", "会计", "出纳", "财务经理" -> "finance";
      case "架构师", "系统架构师", "软件架构师" -> "architect";
      case "程序员", "软件工程师", "前端开发工程师", "后端开发工程师" -> "developer";
      default -> "basic";
    };
    return new Configuration(id, template(id).componentIds(), 0);
  }
  private Position editable(Actor actor, String positionId) {
    new DirectoryAccess(directory, access).position(actor, "directory.manage", positionId);
    return directory.findPosition(positionId).orElseThrow(() -> new IllegalArgumentException("岗位不存在"));
  }
  public EditView edit(Actor actor, String positionId) {
    var position = editable(actor, positionId);
    var configuration = store.workbench(positionId).orElseGet(() -> defaults(position.displayName()));
    return new EditView(positionId, position.displayName(), configuration, TEMPLATES, CARDS);
  }
  public EditView save(Actor actor, String positionId, String templateId, List<String> componentIds, long version) {
    var position = editable(actor, positionId);
    template(templateId);
    if (version < 0 || componentIds == null || componentIds.size() > CARDS.size()
        || new HashSet<>(componentIds).size() != componentIds.size()
        || !CARDS.stream().map(Card::id).toList().containsAll(componentIds))
      throw new IllegalArgumentException("组件编号或配置版本无效");
    var desired = List.copyOf(componentIds);
    var previous = store.workbench(positionId);
    if (previous.isPresent() && previous.get().templateId().equals(templateId)
        && previous.get().componentIds().equals(desired))
      return new EditView(positionId, position.displayName(), previous.get(), TEMPLATES, CARDS);
    var next = new Configuration(templateId, desired, Math.addExact(version, 1));
    store.saveWorkbench(positionId, version, next);
    return new EditView(positionId, position.displayName(), next, TEMPLATES, CARDS);
  }

  public List<Board> mine(Actor actor) {
    if (!actor.superAdmin() && (directory.findPerson(actor.employeeId()).isEmpty()
        || directory.unavailableForWork(actor.employeeId()))) throw new AccessDenied();
    var positions = directory.appointmentsAt(actor.employeeId(), clock.instant()).stream()
        .map(a -> a.positionId()).distinct().sorted().map(directory::findPosition).flatMap(Optional::stream).toList();
    if (positions.isEmpty())
      return List.of(new Board(null,"基础工作台",null,"基础工作台",false,
          CARDS.stream().filter(c -> template("basic").componentIds().contains(c.id())).toList(), EMPLOYEE_TOOLS));
    var names = directory.organizationNames(positions.stream().map(Position::organizationId).distinct().toList());
    var boards = new ArrayList<Board>();
    for (var position : positions) {
      var configuration = store.workbench(position.id()).orElseGet(() -> defaults(position.displayName()));
      var t = template(configuration.templateId());
      var cards = configuration.componentIds().stream()
          .map(id -> CARDS.stream().filter(c -> c.id().equals(id)).findFirst()).flatMap(Optional::stream)
          .filter(c -> visible(actor, position, c))
          .map(c -> Set.of("bank-import","project-intake").contains(c.id()) ? inDepartment(c,position.organizationId()) : c)
          .toList();
      boards.add(new Board(position.id(), position.displayName(), names.get(position.organizationId()),
          t.label(), configuration.version() > 0, cards, EMPLOYEE_TOOLS));
    }
    return List.copyOf(boards);
  }

  private static Card inDepartment(Card card,String organization) {
    var query=new LinkedHashMap<>(card.query());
    query.put("org",organization);
    return new Card(card.id(),card.label(),card.description(),card.route(),Map.copyOf(query));
  }

  private boolean visible(Actor actor, Position position, Card card) {
    var org = position.organizationId();
    return switch(card.id()) {
      case "tasks", "directory" -> true;
      case "customers" -> crm.canRead(actor, org);
      case "interviews" -> crm.canMaintain(actor, org, CustomerCard.Type.PERSON)
          || crm.canMaintain(actor, org, CustomerCard.Type.COMPANY);
      case "follow-ups" -> market.currentPositions(actor).containsKey(position.id());
      case "contracts" -> contracts.mayOpenLedger(actor,org);
      case "contract-follow-up" -> contracts.mayOpenFollowUp(actor,org);
      case "project-intake" -> java.util.stream.Stream.of("projects.manage","projects.read","knowledge.manage","knowledge.read")
          .allMatch(permission -> access.permits(actor,permission,org,actor.employeeId()));
      case "funds", "balances", "bank-import" -> access.permits(actor,"finance.reconcile",org,null);
      case "invoices" -> access.permits(actor,"invoices.read",org,actor.employeeId());
      case "projects", "domain-development", "workflow-design" -> access.permits(actor,"projects.read",org,actor.employeeId());
      default -> false;
    };
  }
}
