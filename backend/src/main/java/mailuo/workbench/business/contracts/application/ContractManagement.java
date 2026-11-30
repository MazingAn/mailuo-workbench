package mailuo.workbench.business.contracts.application;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import java.util.HashSet;
import mailuo.workbench.business.contracts.api.ContractFile;
import mailuo.workbench.business.contracts.api.ContractFile.*;
import mailuo.workbench.business.contracts.api.ContractLifecycle;
import mailuo.workbench.business.contracts.api.ContractPermissions;
import mailuo.workbench.business.contracts.api.ContractPermissions.Operation;
import mailuo.workbench.business.contracts.api.ContractReviews;
import mailuo.workbench.business.crm.api.CustomerContracts;
import mailuo.workbench.business.contracts.port.out.ContractMaterials;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.api.AccessDenied;

public final class ContractManagement implements CustomerContracts {
  private final ContractMaterials materials;
  private final CustomerDirectory customers;
  private final CrmPositionAccess positions;
  private final ResourceAccess access;
  private final ContentLabelPolicy labels;
  private final OriginalFiles originals;
  private final ContractReviews reviews;

  public ContractManagement(ContractMaterials materials, CustomerDirectory customers, CrmPositionAccess positions,
      ResourceAccess access, ContentLabelPolicy labels, OriginalFiles originals, ContractReviews reviews) {
    this.materials = materials; this.customers = customers; this.positions = positions; this.access = access;
    this.labels = labels; this.originals = originals; this.reviews = reviews;
  }

  public static final class Missing extends RuntimeException {}
  private static final class PendingApprovalLink extends RuntimeException {}
  public record Context(List<String> managedOrganizations, List<String> materialOrganizations,
                        String registrationUnavailableReason) {}
  public record IntakeAccess(String organizationId, boolean canReadMaterial) {}
  public record LifecycleAccess(ContractLifecycle.Snapshot state, boolean canReadMaterial) {}
  private static boolean mayReadOriginal(Actor actor,String org,ResourceAccess access,ContentLabelPolicy labels) {
    return access.permits(actor,ContractPermissions.ORIGINAL,org,null)
        && labels.covers(actor,ContractPermissions.WHOLE.labels());
  }
  private static boolean mayManage(Actor actor,String org,CrmPositionAccess positions,ResourceAccess access) {
    return access.permits(actor,ContractPermissions.MANAGE,org,null) && positions.canMaintain(actor,org);
  }
  public static boolean canRegister(Actor actor,String org,CrmPositionAccess positions,ResourceAccess access,ContentLabelPolicy labels) {
    return mayReadOriginal(actor,org,access,labels) && mayManage(actor,org,positions,access);
  }
  public boolean canRegister(Actor actor,String org) { return canRegister(actor,org,positions,access,labels); }
  public Context context(Actor actor) {
    var assigned = positions.readableOrganizations(actor).stream().filter(org -> positions.canMaintain(actor, org)).sorted().toList();
    var managed = assigned.stream().filter(org -> access.permits(actor, ContractPermissions.MANAGE, org, null)).toList();
    var material = managed.stream().filter(org -> mayReadOriginal(actor, org, access, labels)).toList();
    String reason = null;
    if (managed.isEmpty()) reason = assigned.isEmpty()
        ? "登记合同需要在客户负责部门有有效的客户维护岗位。"
        : "有客户维护岗位，但任职部门尚未授予「维护合同」权限。";
    return new Context(managed, material, reason);
  }
  public void requireRegistration(Actor actor,String customerId) {
    var org = customers.requireReadable(actor,customerId).organizationId();
    if (!mayManage(actor,org,positions,access)) throw new AccessDenied();
  }
  public IntakeAccess requireIntake(Actor actor, String customerId, boolean includesMaterial) {
    var customer = customers.requireReadable(actor, customerId);
    var org = customer.organizationId();
    var canReadMaterial = mayReadOriginal(actor, org, access, labels);
    if (!mayManage(actor, org, positions, access) || includesMaterial && !canReadMaterial) throw new AccessDenied();
    if (!customer.enabled()) throw new IllegalStateException("客户已停用，无法录入合同");
    return new IntakeAccess(org, canReadMaterial);
  }

  public void requireIntakeDiscovery(Actor actor) {
    if (context(actor).materialOrganizations().isEmpty()) throw new AccessDenied();
  }

  public mailuo.workbench.business.contracts.api.ContractIntake.CustomerLink linkCustomer(Actor actor, String customerId) {
    var customer = customers.requireReadable(actor, customerId);
    var rights = requireIntake(actor, customerId, true);
    return new mailuo.workbench.business.contracts.api.ContractIntake.CustomerLink(customerId, customer.name(), rights.organizationId());
  }

  public mailuo.workbench.business.contracts.api.ContractIntake.Parties suggestPartyA(Actor actor, List<String> names) {
    var suggestion = customers.suggestCompany(actor, names, Set.copyOf(context(actor).materialOrganizations()));
    mailuo.workbench.business.contracts.api.ContractIntake.CustomerLink customer = null;
    if (suggestion.isPresent()) {
      try { customer = linkCustomer(actor, suggestion.get().id()); }
      catch (AccessDenied | CustomerDirectory.Missing | IllegalStateException outside) { /* The suggestion may have become unavailable. */ }
    }
    return new mailuo.workbench.business.contracts.api.ContractIntake.Parties(names, customer, false);
  }
  private State get(String id) { return materials.state(id).orElseThrow(Missing::new); }
  private String organization(Actor actor, State state) {
    if (state.organizationId() != null) return state.organizationId();
    try { return customers.requireReadable(actor, state.record().customerId()).organizationId(); }
    catch (CustomerDirectory.Missing missing) { throw new Missing(); }
  }
  private record View(State state, String org, Approvals.Request review, Material released, Item item, boolean author) {}
  private record Rights(boolean original, boolean author, boolean reviewer, boolean finance, boolean technical,
                        boolean maintainsRegister, boolean deletesRegister) {
    boolean any() { return original || finance || technical; }
  }
  private Rights rights(Actor actor,String org) {
    var original = mayReadOriginal(actor,org,access,labels);
    var maintainsRegister = mayManage(actor,org,positions,access);
    var author = original && maintainsRegister;
    return new Rights(original,author,original && access.permits(actor,"approvals.review",org,null),
        access.permits(actor,ContractPermissions.FINANCE,org,null) && labels.covers(actor,ContractPermissions.BUSINESS_PART.labels()),
        access.permits(actor,ContractPermissions.TECHNICAL,org,null) && labels.covers(actor,ContractPermissions.TECHNICAL_PART.labels()),
        maintainsRegister, access.permits(actor, ContractPermissions.DELETE, org, null));
  }
  private View view(Actor actor, State state) { return view(actor,state,new HashMap<>()); }
  private View view(Actor actor, State state, Map<String,Rights> scopes) {
    return view(actor, state, scopes, true);
  }
  private View view(Actor actor, State state, Map<String,Rights> scopes, boolean recoverApproval) {
    var org = organization(actor,state);
    var rights = scopes.computeIfAbsent(org, key -> rights(actor,key));
    if (!rights.any()) throw new Missing();
    var author = rights.author();
    var original = rights.original();
    if (state.submittedBy() != null && state.approvalId() == null && (author || rights.reviewer())) {
      if (!recoverApproval) throw new PendingApprovalLink();
      state = completeFrozen(get(state.record().id()),org);
    }
    var reviewer = rights.reviewer() && state.approvalId() != null
        && !actor.employeeId().equals(state.submittedBy());
    var review = state.approvalId() == null ? null : reviews.find(state.approvalId()).orElseThrow(
        () -> new IllegalStateException("合同关联审批不存在"));
    var status = review != null ? review.status().name() : state.submittedBy() == null ? "DRAFT" : "PENDING";
    var released = "APPROVED".equals(status) ? state.draft() : state.published();
    var finance = released != null && rights.finance();
    var technical = released != null && rights.technical();
    boolean canReview = reviewer && "PENDING".equals(status);
    var rec = state.record();
    boolean internal = author || canReview;
    if (!internal && !finance && !technical && !(original && released != null)) throw new Missing();
    var visible = internal ? state.draft() : released;
    var item = new Item(rec.id(), rec.number(), rec.title(), rec.customerId(), visible.revision(), internal ? status : "APPROVED",
        author && !"PENDING".equals(status), canReview, original && visible.original() != null, finance, technical,
        visible.signedOn(), state.lifecycle().status(), rights.maintainsRegister(), internal,
        rights.deletesRegister() && !"PENDING".equals(status));
    return new View(state,org,review,released,item,author);
  }
  public Item item(Actor actor,String id) { return view(actor,get(id)).item(); }

  private View readOnly(Actor actor, String id) {
    return readOnly(actor, get(id));
  }

  private View readOnly(Actor actor, State state) {
    return readOnly(actor, state, new HashMap<>());
  }

  private View readOnly(Actor actor, State state, Map<String,Rights> scopes) {
    try { return view(actor, state, scopes, false); }
    catch (PendingApprovalLink pending) { throw new Missing(); }
  }

  public Item readOnlyItem(Actor actor, String id) { return readOnly(actor, id).item(); }

  public record SigningCustomer(String id, String name) {}
  public java.util.Optional<SigningCustomer> signingCustomer(Actor actor, String contractId) {
    var id = readOnlyItem(actor, contractId).customerId();
    if (id == null || id.isBlank()) return java.util.Optional.empty();
    try {
      var customer = customers.requireReadable(actor, id);
      return java.util.Optional.of(new SigningCustomer(customer.id(), customer.name()));
    } catch (CustomerDirectory.Missing | AccessDenied unavailable) { return java.util.Optional.empty(); }
  }

  Item readOnlyItem(Actor actor, State registered) { return readOnly(actor, registered).item(); }

  record ReadPrice(String amount, String currency, boolean draft, long revision, String signedOn) {}
  ReadPrice readOnlyPrice(Actor actor, State registered) {
    return readOnlyPrice(readOnly(actor, registered));
  }
  java.util.function.Function<State, ReadPrice> priceReader(Actor actor) {
    var scopes = new HashMap<String,Rights>();
    return state -> readOnlyPrice(readOnly(actor, state, scopes));
  }
  private ReadPrice readOnlyPrice(View view) {
    if (!view.item().canViewDraft() && !view.item().canFinance()) throw new AccessDenied();
    var material = view.item().canViewDraft() ? view.state().draft() : view.released();
    return new ReadPrice(material.amount(), material.currency(), view.item().canViewDraft() && !"APPROVED".equals(view.item().status()),
        material.revision(), material.signedOn());
  }

  public record ResourceFacts(Item item, mailuo.workbench.business.contracts.api.ContractIntake.Details intake,
                              Finance finance, Technical technical) {}

  public ResourceFacts resourceFacts(Actor actor, String id) {
    var current = readOnly(actor, id);
    var item = current.item();
    var intake = item.canViewDraft() ? current.state().draft().intake() : null;
    return new ResourceFacts(item, intake, item.canFinance() ? finance(current, id) : null,
        item.canTechnical() ? technical(current, id) : null);
  }

  public List<Item> exactNames(Actor actor, List<String> terms, int limit) {
    if (terms.isEmpty() || terms.size() > 512 || limit < 1 || limit > 51) throw new IllegalArgumentException("合同名称查询无效");
    var result = new ArrayList<Item>();
    var scopes = new HashMap<String, Rights>();
    try (var matches = materials.named(terms)) {
      var rows = matches.iterator();
      while (result.size() < limit && rows.hasNext()) {
        var state = rows.next();
        try { result.add(view(actor, state, scopes, false).item()); }
        catch (AccessDenied | Missing | PendingApprovalLink unavailable) { /* Invisible to this reader. */ }
      }
    }
    return List.copyOf(result);
  }

  private boolean underReview(State state) {
    if (state.submittedBy() == null) return false;
    if (state.approvalId() == null) return true;
    return reviews.find(state.approvalId()).orElseThrow(
        () -> new IllegalStateException("合同关联审批不存在")).status() == Approvals.Status.PENDING;
  }

  public void delete(Actor actor, String id, Instant at) {
    var state = get(id);
    if (!rights(actor, organization(actor, state)).deletesRegister()) throw new AccessDenied();
    if (underReview(state)) throw new IllegalStateException("审核中的合同暂不能删除");
    materials.delete(state, actor.employeeId(), at);
  }

  public LifecycleAccess requireLifecycleMaintenance(Actor actor, String id) {
    var state = get(id);
    var org = organization(actor, state);
    if (!mayManage(actor, org, positions, access)) throw new Missing();
    return new LifecycleAccess(state.lifecycle(), mayReadOriginal(actor, org, access, labels));
  }

  public record FollowUpScope(State contract, boolean allNodes) {}

  public FollowUpScope followUp(Actor actor, String id) {
    var state = get(id);
    var org = organization(actor, state);
    var rights = rights(actor, org);
    if (rights.author()) return new FollowUpScope(state, true);
    var current = view(actor, state);
    if (!current.item().canFinance() || current.released() == null) throw new Missing();
    var released = current.released();
    var masked = new State(state.record(), org, released, null, null, null, state.lifecycle().forReader(false));
    return new FollowUpScope(masked, false);
  }

  public boolean canReceivePaymentFollowUp(String employee, String contractId, long revision) {
    try {
      var current = view(new Actor(employee), get(contractId));
      return current.item().canFinance() && current.released().revision() == revision;
    } catch (Missing | AccessDenied | PendingApprovalLink unavailable) {
      return false;
    }
  }

  public boolean canReceiveDeliveryFollowUp(String employee, String organizationId) {
    return organizationId != null && rights(new Actor(employee), organizationId).author();
  }

  public enum VerificationStatus { ALLOWED, DENIED, UNAVAILABLE }
  public record Verification(VerificationStatus status, String reason) {}
  public record VerificationTarget(String id, String number, String title) {}

  /** 使用合同用例的当前授权和状态判断，只返回判定。 */
  public Verification verifyAccess(Actor actor, String id, Operation operation) {
    try {
      var state = get(id);
      if (operation == Operation.DELETE)
        return verification(rights(actor, organization(actor, state)).deletesRegister() && !underReview(state));
      var current = view(actor, state, new HashMap<>(), false);
      var item = current.item();
      boolean allowed = switch (operation) {
        case VIEW -> true;
        case EDIT -> item.canEdit();
        case DELETE -> item.canDelete();
        case SUBMIT -> current.author() && hasSubmissionMaterials(current.state());
        case OPEN_ORIGINAL -> item.canOpenOriginal();
        case READ_FINANCE -> item.canFinance();
        case READ_TECHNICAL -> item.canTechnical();
      };
      return verification(allowed);
    } catch (Missing | AccessDenied hidden) {
      return new Verification(VerificationStatus.DENIED, "该员工当前无法访问此合同");
    } catch (PendingApprovalLink pending) {
      return new Verification(VerificationStatus.UNAVAILABLE, "合同审批关联尚未完成，暂无法验证");
    }
  }

  private static Verification verification(boolean allowed) {
    return allowed ? new Verification(VerificationStatus.ALLOWED, "满足当前权限和合同状态")
        : new Verification(VerificationStatus.DENIED, "当前授权或合同状态不满足所选操作");
  }

  public List<VerificationTarget> verificationTargets(Actor actor, int offset, int limit) {
    return list(actor, offset, limit, false, false).stream()
        .map(item -> new VerificationTarget(item.id(), item.number(), item.title())).toList();
  }

  @Override public List<Node> forCustomer(Actor actor, String customerId, boolean includeRegisterTitles) {
    return forCustomer(actor,customerId,includeRegisterTitles,true);
  }
  @Override public List<Node> forConversation(Actor actor, String customerId) {
    return forCustomer(actor,customerId,false,false);
  }
  private List<Node> forCustomer(Actor actor, String customerId, boolean includeRegisterTitles, boolean recoverApproval) {
    if (includeRegisterTitles) customers.requireReadable(actor, customerId);
    var result = new ArrayList<Node>();
    var scopes = new HashMap<String,Rights>();
    for (var state : materials.forCustomer(customerId)) {
      Item visible;
      try {
        visible = view(actor, state, scopes, recoverApproval).item();
      } catch (Missing | PendingApprovalLink hidden) {
        if (!includeRegisterTitles) continue;
        visible = null;
      }
      result.add(new Node(state.record().id(), state.record().title(), visible == null ? null : new CustomerContracts.ContractView(
          visible.id(), visible.number(), visible.title(), visible.customerId(), visible.revision(), visible.status(),
          visible.canEdit(), visible.canReview(), visible.canOpenOriginal(), visible.canFinance(), visible.canTechnical(),
          visible.signedOn(), visible.fulfillmentStatus().name(), visible.canMaintainFulfillment(), visible.canViewDraft(), visible.canDelete())));
    }
    return List.copyOf(result);
  }
  public List<Item> list(Actor actor, int offset, int limit, boolean reviewOnly) {
    return list(actor, offset, limit, reviewOnly, true);
  }

  public List<Item> list(Actor actor, int offset, int limit, boolean reviewOnly, ContractLifecycle.Status fulfillmentStatus) {
    return list(actor, offset, limit, reviewOnly, true, fulfillmentStatus, false);
  }

  public List<Item> ledger(Actor actor, int offset, int limit, ContractLifecycle.Status fulfillmentStatus) {
    return list(actor, offset, limit, false, true, fulfillmentStatus, true);
  }

  private List<Item> list(Actor actor, int offset, int limit, boolean reviewOnly, boolean recoverApproval) {
    return list(actor, offset, limit, reviewOnly, recoverApproval, null, false);
  }

  private List<Item> list(Actor actor, int offset, int limit, boolean reviewOnly, boolean recoverApproval,
      ContractLifecycle.Status fulfillmentStatus, boolean allowRegisterOnly) {
    if (offset < 0 || offset > 1000000 || limit < 1 || limit > 100) throw new IllegalArgumentException("分页范围无效");
    var result = new ArrayList<Item>();
    var scopes = new HashMap<String,Rights>();
    var visibleOrganizations = new HashSet<String>();
    for (var org : materials.organizations()) {
      var current = rights(actor,org);
      if (reviewOnly ? current.reviewer() : current.any() || allowRegisterOnly && registerAccess(current)) {
        scopes.put(org,current);
        visibleOrganizations.add(org);
      }
    }
    var organizations = Set.copyOf(visibleOrganizations);
    boolean legacy = !reviewOnly && positions.readableOrganizations(actor).stream()
        .map(org -> scopes.computeIfAbsent(org,key -> rights(actor,key)))
        .anyMatch(current -> current.author() || allowRegisterOnly && registerAccess(current));
    var cursor = "";
    while (result.size() < limit) {
      var rows = materials.after(cursor,100,organizations,legacy,reviewOnly,fulfillmentStatus);
      for (var state : rows) {
        cursor = state.record().id();
        try {
          var item = allowRegisterOnly ? ledgerItem(actor, state, scopes) : view(actor,state,scopes,recoverApproval).item();
          if (reviewOnly && !item.canReview()) continue;
          if (offset > 0) offset--; else result.add(item);
          if (result.size() == limit) break;
        } catch (Missing | PendingApprovalLink hidden) { continue; }
      }
      if (rows.size() < 100) break;
    }
    return List.copyOf(result);
  }

  private static boolean registerAccess(Rights rights) {
    return rights.maintainsRegister() || rights.deletesRegister();
  }

  /** 工作台入口沿用合同台账与跟进节点的部门资格，具体合同仍按发布状态逐条投影。 */
  public boolean mayOpenLedger(Actor actor, String organizationId) {
    var current = rights(actor, organizationId);
    return current.any() || registerAccess(current);
  }

  public boolean mayOpenFollowUp(Actor actor, String organizationId) {
    var current = rights(actor, organizationId);
    return current.author() || current.finance();
  }

  private Item ledgerItem(Actor actor, State state, Map<String,Rights> scopes) {
    try {
      return view(actor, state, scopes).item();
    } catch (Missing hidden) {
      var org = organization(actor, state);
      var rights = scopes.computeIfAbsent(org, key -> rights(actor, key));
      if (!registerAccess(rights)) throw hidden;
      var record = state.record();
      var lifecycle = state.lifecycle().forReader(false);
      return new Item(record.id(), record.number(), record.title(), record.customerId(), 0, "RESTRICTED",
          false, false, false, false, false, lifecycle.signedOn(), lifecycle.status(), rights.maintainsRegister(), false,
          rights.deletesRegister() && !underReview(state));
    }
  }
  private void version(Material material, long expected) {
    if (material.revision() != expected) throw new IllegalStateException("合同版本已变化，请重新打开核对");
  }
  private View editable(Actor actor, String id, long revision) {
    var current = view(actor,get(id));
    if (!current.author()) throw new AccessDenied();
    if (!current.item().canEdit()) throw new IllegalStateException("合同材料正在审批");
    version(current.state().draft(),revision);
    return current;
  }
  public Draft draft(Actor actor, String id) {
    var current = view(actor,get(id));
    if (!current.author() && !current.item().canReview()) throw new AccessDenied();
    var material = current.state().draft();
    return new Draft(current.item(), material.amount(), material.currency(), material.amountSource(), material.technicalExcerpt(),
        material.technicalSource(), material.filename(), current.state().submittedBy(),
        current.review() == null ? null : current.review().reason(), material.intake());
  }
  /** Same visible version and field grants as the draft, finance, technical and original readers. */
  public Draft readableMaterial(Actor actor, String id) {
    var current = view(actor, get(id));
    var item = current.item();
    boolean internal = item.canViewDraft();
    var material = internal ? current.state().draft() : current.released();
    boolean money = internal || item.canFinance();
    boolean technical = internal || item.canTechnical();
    return new Draft(item, money ? material.amount() : null, money ? material.currency() : null,
        money ? material.amountSource() : null, technical ? material.technicalExcerpt() : null,
        technical ? material.technicalSource() : null, item.canOpenOriginal() ? material.filename() : null,
        null, null, internal ? material.intake() : null);
  }
  public Draft save(Actor actor, String id, Fields fields) {
    var current = editable(actor,id,fields.revision());
    var old = current.state().draft();
    // 旧客户端省略签署日期时沿用当前值。新客户端以空串明确清除错误登记。
    String signedOn = fields.signedOn() == null ? old.signedOn() : fields.signedOn();
    var next = new Material(old.revision()+1, fields.amount().toPlainString(),fields.currency(),fields.amountSource(),
        fields.technicalExcerpt(),fields.technicalSource(), old.filename(), old.original(),
        signedOn == null || signedOn.isEmpty() ? null : signedOn, old.intake());
    materials.save(current.state(),current.org(),next,current.released());
    return draft(actor,id);
  }
  public Draft upload(Actor actor, String id, long revision, String name, InputStream bytes) throws IOException {
    var current = editable(actor,id,revision);
    var filename = ContractFile.text(name,180);
    if (filename.contains("/") || filename.contains("\\") || filename.codePoints().anyMatch(Character::isISOControl))
      throw new IllegalArgumentException("原件名称无效");
    var blob = originals.put(bytes);
    if (blob.size() == 0) throw new IllegalArgumentException("请提交有内容的合同原件");
    var old = current.state().draft();
    var next = new Material(old.revision()+1,old.amount(),old.currency(),old.amountSource(),old.technicalExcerpt(),old.technicalSource(),filename,blob,old.signedOn(),old.intake());
    materials.save(current.state(),current.org(),next,current.released());
    return draft(actor,id);
  }
  public record Download(String filename, long size, String sha256, InputStream stream) {}
  public Download open(Actor actor, String id, long revision) throws IOException {
    var current = view(actor,get(id));
    if (!current.item().canOpenOriginal()) throw new AccessDenied();
    var material = current.author() || current.item().canReview() ? current.state().draft() : current.released();
    version(material,revision);
    return new Download(material.filename(),material.original().size(),material.original().sha256(),originals.openVerified(material.original()));
  }
  public Item submit(Actor actor, Submission input, String boundOrganization) {
    var current = view(actor,get(input.contractId()));
    if (!current.author() || (boundOrganization != null && !boundOrganization.equals(current.org()))) throw new AccessDenied();
    version(current.state().draft(),input.revision());
    if (!input.confirmed()) throw new IllegalArgumentException("需确认已核对合同原件");
    var state = submitCurrent(actor,current.state(),current.org());
    return view(actor,state).item();
  }

  public Item submitForWorkflow(Actor actor, Submission input) {
    var state = get(input.contractId());
    var org = submissionOrganization(actor,state,input);
    if (state.draft().revision() == input.revision() && state.approvalId() == null) {
      if (state.submittedBy() != null && !actor.employeeId().equals(state.submittedBy()))
        throw new IllegalStateException("该合同版本已有其他送审人");
      state = submitCurrent(actor,state,org);
    }
    return submissionReceipt(actor,input,state,org);
  }

  private State submitCurrent(Actor actor, State state, String org) {
    if (!hasSubmissionMaterials(state))
      throw new IllegalArgumentException("请对照原件核对价款、技术条款及出处，再确认送审");
    if (state.submittedBy() == null) {
      materials.freeze(state,actor.employeeId());
      var latest = get(state.record().id());
      if (latest.draft().revision() != state.draft().revision()) return latest;
      state = latest;
    }
    return completeFrozen(state,org);
  }

  public Item committedSubmission(Actor actor, Submission input) {
    var state = get(input.contractId());
    return submissionReceipt(actor,input,state,submissionOrganization(actor,state,input));
  }

  private String submissionOrganization(Actor actor, State state, Submission input) {
    var org = organization(actor,state);
    if (!canRegister(actor,org)) {
      // 不可见合同沿用未找到响应。检查可见性不能替申请人补办审批。
      try { view(actor,state,new HashMap<>(),false); }
      catch (PendingApprovalLink pending) { throw new AccessDenied(); }
      throw new AccessDenied();
    }
    if (!input.confirmed()) throw new IllegalArgumentException("需确认已核对合同原件");
    return org;
  }

  private Item submissionReceipt(Actor actor, Submission input, State state, String org) {
    // 归档先于审批关联。只有完成关联或已正常推进新版才能证明该版已完成送审。
    if (state.draft().revision() < input.revision()
        || (state.draft().revision() == input.revision() && state.approvalId() == null))
      throw new IllegalStateException("该合同版本尚未完成送审");
    var saved = materials.submittedVersion(input.contractId(),input.revision())
        .orElseThrow(() -> new IllegalStateException("该合同版本没有送审回执"));
    if (!actor.employeeId().equals(saved.employeeId())) throw new IllegalStateException("该合同版本已有其他送审人");
    var archivedOrg = saved.organizationId() == null ? org : saved.organizationId();
    if (!org.equals(archivedOrg) && !canRegister(actor,archivedOrg)) throw new AccessDenied();
    var rights = rights(actor,archivedOrg);
    var record = state.record();
    return new Item(record.id(),record.number(),record.title(),record.customerId(),input.revision(),"PENDING",
        false,false,true,saved.hadPublishedMaterial() && rights.finance(),
        saved.hadPublishedMaterial() && rights.technical(),saved.signedOn(),state.lifecycle().status(),rights.author(),true, false);
  }
  private boolean hasSubmissionMaterials(State state) {
    var draft = state.draft();
    return draft.original() != null && draft.amount() != null && draft.currency() != null && draft.amountSource() != null
        && draft.technicalExcerpt() != null && draft.technicalSource() != null;
  }
  private State completeFrozen(State state, String org) {
    if (state.approvalId() != null || state.submittedBy() == null) return state;
    if (state.organizationId() == null)
      state = new State(state.record(),org,state.draft(),state.submittedBy(),null,state.published(),state.lifecycle());
    materials.archive(state);
    var review = reviews.submit(new Actor(state.submittedBy()),state.record().id(),state.draft().revision(),state.organizationId());
    materials.link(state,review.id());
    return get(state.record().id());
  }
  public Item decide(Actor actor, String id, Decision decision) {
    var state = get(id);
    var org = organization(actor,state);
    access.require(actor,"approvals.review",org,null);
    access.require(actor,ContractPermissions.ORIGINAL,org,null);
    if (!labels.covers(actor,ContractPermissions.WHOLE.labels())) throw new AccessDenied();
    if (actor.employeeId().equals(state.submittedBy())) throw new AccessDenied();
    version(state.draft(),decision.revision());
    if (!decision.confirmed() || state.approvalId() == null) throw new IllegalArgumentException("请先核对本版原件及接收方摘录");
    var review = reviews.decide(actor,state.approvalId(),decision.approve(),decision.reason());
    var rec = state.record();
    return new Item(id,rec.number(),rec.title(),rec.customerId(),decision.revision(),review.status().name(),
        false,false,false,false,false,state.draft().signedOn(),state.lifecycle().status(),
        mayManage(actor,org,positions,access),false,
        rights(actor,org).deletesRegister() && review.status() != Approvals.Status.PENDING);
  }
  public Finance finance(Actor actor, String id) {
    return finance(view(actor,get(id)),id);
  }
  private Finance finance(View current, String id) {
    if (!current.item().canFinance()) throw new AccessDenied();
    var material = current.released();
    return new Finance(id,material.revision(),material.amount(),material.currency(),material.amountSource());
  }
  public Technical technical(Actor actor, String id) {
    return technical(view(actor,get(id)),id);
  }
  private Technical technical(View current, String id) {
    if (!current.item().canTechnical()) throw new AccessDenied();
    var material = current.released();
    return new Technical(id,material.revision(),material.technicalExcerpt(),material.technicalSource());
  }
  public String organizationForSubmit(Actor actor, String id) { return organization(actor,get(id)); }
}
