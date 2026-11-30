package mailuo.workbench.business.workforce;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClients;
import com.mongodb.event.CommandListener;
import com.mongodb.event.CommandStartedEvent;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import mailuo.workbench.bootstrap.ops.CustomerInterviewActions;
import mailuo.workbench.bootstrap.ops.CustomerInterviewActions.Form;
import mailuo.workbench.bootstrap.ops.CustomerInterviewActions.Receipt;
import mailuo.workbench.bootstrap.wiring.DirectoryIdentityView;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomers;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.api.CustomerPermissions;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoCommercialStaff;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoFollowUps;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoInterviewActions;
import mailuo.workbench.business.workforce.api.CommercialStaff.Capability;
import mailuo.workbench.business.workforce.application.CommercialWorkforce;
import mailuo.workbench.business.workforce.application.CustomerFollowUpHistory;
import mailuo.workbench.business.workforce.port.out.InterviewActionStore;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoReferences;
import mailuo.workbench.platform.directory.application.DirectoryEditor;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.application.PermissionCatalog;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks;
import mailuo.workbench.platform.task.application.WorkTasks;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

class InterviewActionMongoTests {
  private static final Instant DUE = Instant.parse("2026-11-30T07:00:00Z");
  private static final String PERSON = "review-person", COMPANY = "review-company";

  private Form form(String request, String contact) {
    return new Form(request, COMPANY, "巡检试点", "两处厂区分项报价", "发清单", contact,
        null, null, "设备科", "将分项报价清单发给周岚", DUE);
  }

  @Test
  @EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO", matches=".+")
  void recoverAfterInterruptedCommitAndRecheckEveryResource() throws Exception {
    var interviewBatches = new AtomicInteger();
    var customerBatches = new AtomicInteger();
    var settings = MongoClientSettings.builder()
        .applyConnectionString(new ConnectionString(System.getenv("MAILUO_DIRECTORY_TEST_MONGO")))
        .addCommandListener(new CommandListener() {
          @Override public void commandStarted(CommandStartedEvent event) {
            var target = event.getCommand().get(event.getCommandName());
            if (!target.isString()) return;
            if ("aggregate".equals(event.getCommandName()) && "crm_interview_actions".equals(target.asString().getValue())) interviewBatches.incrementAndGet();
            if ("find".equals(event.getCommandName()) && "directory_customers".equals(target.asString().getValue())) customerBatches.incrementAndGet();
          }
        }).build();
    try (var client = MongoClients.create(settings)) {
      var db = client.getDatabase("mailuo_qa_interview_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var clock = Clock.fixed(Instant.parse("2026-11-28T00:00:00Z"), ZoneOffset.UTC);
        var directory = new MongoDirectory(db);
        var editor = new DirectoryEditor(directory, clock);
        var admin = new Actor("admin", true);
        var manager = new Actor("chen", false, Set.of(), List.of());
        var colleague = new Actor("lin", false, Set.of(), List.of());
        editor.ensureOrganization("sales", "设备商务部", null);
        editor.ensurePosition("crm", "客户维护", "sales");
        for (var staff : List.of(manager, colleague)) {
          editor.ensurePerson(staff.employeeId(), staff.employeeId());
          editor.startAppointment(staff.employeeId(), "crm", Instant.EPOCH);
        }
        var access = new AccessControl(null, new DirectoryIdentityView(directory), clock,
            new PermissionCatalog(List.of(CustomerPermissions.module())));
        var positions = new CommercialWorkforce(directory, new MongoReferences(db), access, new MongoCommercialStaff(db), clock);
        positions.configure(admin, "crm", 0, Set.of(Capability.CUSTOMER_MAINTAINER));
        var records = new MongoFollowUps(db);
        var crm = new CrmCustomers(new MongoCustomers(db), directory, c -> true, positions, records::hasHistory, clock);
        crm.create(manager, new CustomerCard(COMPANY, "林浦", "sales", null, null, null, null, null, true, 0));
        crm.create(manager, new CustomerCard(PERSON, "周岚", "sales", null, null, null, null, null, true, 0, Type.PERSON, COMPANY));
        var visits = new CustomerFollowUpHistory(crm, positions, directory, records, clock);
        var tasks = new WorkTasks(new MongoWorkTasks(db), directory, clock, access);
        var journal = new MongoInterviewActions(db);
        var mapper = JsonMapper.builder().build();
        var actions = new CustomerInterviewActions(crm, positions, visits, tasks, directory, journal, mapper);
        var interrupted = new InterviewActionStore() {
          public List<InterviewTask> confirmedForTasks(Set<String> ids) { return journal.confirmedForTasks(ids); }
          public Optional<Plan> find(String employee, String request) { return journal.find(employee, request); }
          public Optional<Plan> confirmedInterview(String employee, String customer, String id) { return journal.confirmedInterview(employee, customer, id); }
          public Plan reserve(String employee, String request, Plan plan) { return journal.reserve(employee, request, plan); }
          public void finish(String employee, String request, String id) { throw new IllegalStateException("模拟写回执前断线"); }
        };
        var input = form("req-1", "顾遥");
        var failed = new CustomerInterviewActions(crm, positions, visits, tasks, directory, interrupted, mapper);
        assertTrue(actions.saved(manager, PERSON, input.requestId()).isEmpty());
        assertThrows(IllegalStateException.class, () -> failed.confirm(manager, PERSON, input));
        assertTrue(actions.saved(manager, PERSON, input.requestId()).isEmpty());
        String pendingTaskId = journal.find(manager.employeeId(), input.requestId()).orElseThrow().taskId();
        assertTrue(actions.taskSources(manager, List.of(pendingTaskId)).isEmpty());
        assertThrows(IllegalStateException.class, () -> actions.confirm(manager, PERSON, form("req-1", "换一个人")));

        var receipts = new HashSet<Receipt>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
          Callable<Receipt> confirm = () -> actions.confirm(manager, PERSON, input);
          for (var future : threads.invokeAll(List.of(confirm, confirm, confirm, confirm))) receipts.add(future.get());
        }
        assertEquals(1, receipts.size());
        var receipt = receipts.iterator().next();
        assertEquals(receipt, actions.forInterview(manager, PERSON, receipt.interviewId()).orElseThrow());
        assertTrue(actions.forInterview(colleague, PERSON, receipt.interviewId()).isEmpty());
        assertTrue(actions.forInterview(manager, COMPANY, receipt.interviewId()).isEmpty());
        assertEquals(receipt, actions.saved(manager, PERSON, "req-1").orElseThrow());
        assertTrue(actions.saved(colleague, PERSON, "req-1").isEmpty());
        assertTrue(actions.saved(manager, COMPANY, "req-1").isEmpty());
        assertThrows(CustomerDirectory.Missing.class, () -> visits.detail(manager, COMPANY, receipt.interviewId()));
        assertEquals("两处厂区分项报价", visits.detail(manager, PERSON, receipt.interviewId()).outcome());
        var contact = crm.requireReadable(manager, receipt.contactId());
        assertEquals("顾遥", contact.name());
        assertEquals(COMPANY, contact.companyId());
        assertEquals("设备科", contact.notes());
        var task = tasks.read(manager, receipt.taskId());
        assertEquals(DUE, task.dueAt());
        assertEquals(manager.employeeId(), task.ownerId());
        assertThrows(WorkTasks.Forbidden.class, () -> tasks.read(colleague, receipt.taskId()));
        assertEquals(1, db.getCollection("work_tasks").countDocuments());
        assertEquals(1, db.getCollection("market_follow_ups").countDocuments());
        assertEquals(1, db.getCollection("directory_customers").countDocuments(new Document("name", "顾遥")));

        // A concurrent first confirmation has one immutable reservation and one set of domain records.
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
          Callable<Receipt> confirm = () -> actions.confirm(manager, PERSON, form("req-2", "陆遥"));
          var results = new HashSet<Receipt>();
          for (var future : threads.invokeAll(List.of(confirm, confirm, confirm, confirm))) results.add(future.get());
          assertEquals(1, results.size());
        }
        assertEquals(2, db.getCollection("work_tasks").countDocuments());
        assertEquals(2, db.getCollection("market_follow_ups").countDocuments());
        assertEquals(1, db.getCollection("directory_customers").countDocuments(new Document("name", "陆遥")));
        var reused = actions.confirm(manager, PERSON, form("req-3", "顾遥"));
        assertTrue(receipt.contactCreated());
        assertFalse(reused.contactCreated());
        assertEquals(receipt.contactId(), reused.contactId());
        assertEquals(1, db.getCollection("directory_customers").countDocuments(new Document("name", "顾遥")));
        var done = tasks.complete(manager, task.id(), task.version());
        assertEquals(DUE, done.dueAt());
        assertEquals(DUE, tasks.read(manager, task.id()).dueAt());
        var old = tasks.create(manager, "manual", "普通待办", null, manager.employeeId(), "sales");
        var mixed = List.of(old.id(), receipt.taskId(), reused.taskId(), receipt.taskId(), "no-task");
        interviewBatches.set(0);
        customerBatches.set(0);
        var batch = actions.taskSources(manager, mixed);
        assertEquals(Set.of(new CustomerInterviewActions.TaskSource(receipt.taskId(), PERSON, receipt.interviewId(), "周岚", "巡检试点"),
            new CustomerInterviewActions.TaskSource(reused.taskId(), PERSON, reused.interviewId(), "周岚", "巡检试点")), Set.copyOf(batch));
        assertEquals(2, batch.size());
        assertEquals(1, interviewBatches.get());
        assertEquals(1, customerBatches.get());
        assertTrue(actions.taskSources(colleague, mixed).isEmpty()); // 有访谈维护权，缺任务读权。
        assertThrows(IllegalArgumentException.class, () -> actions.taskSources(manager, java.util.Collections.nCopies(101, old.id())));
        positions.configure(admin, "crm", 1, Set.of());
        assertTrue(actions.taskSources(manager, mixed).isEmpty());
        var readOnly = new Actor(manager.employeeId(), false, Set.of("customers.person.read"),
            List.of(new Actor.Authority(Set.of("customers.person.read"), AccessGrant.Scope.ALL, Set.of())));
        assertEquals(PERSON, crm.requireReadable(readOnly, PERSON).id());
        assertTrue(actions.taskSources(readOnly, mixed).isEmpty()); // 仍持有待办且能读客户档案，缺访谈权限。
        assertThrows(CustomerDirectory.Missing.class, () -> actions.saved(manager, PERSON, "req-1"));
        assertThrows(CustomerDirectory.Missing.class, () -> actions.forInterview(manager, PERSON, receipt.interviewId()));
        assertThrows(CustomerDirectory.Missing.class, () -> actions.confirm(manager, PERSON, input));
      } finally {
        db.drop();
      }
    }
  }
}
