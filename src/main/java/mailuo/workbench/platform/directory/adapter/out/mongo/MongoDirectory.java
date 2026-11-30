package mailuo.workbench.platform.directory.adapter.out.mongo;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.or;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Projections.fields;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.combine;
import static com.mongodb.client.model.Updates.inc;
import static com.mongodb.client.model.Updates.push;
import static com.mongodb.client.model.Updates.set;
import static com.mongodb.client.model.Updates.unset;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.directory.port.out.PositionWorkbenchStore;
import org.bson.Document;
import org.bson.conversions.Bson;

/** 目录持久化。任职和不可覆盖的修订历史保存在同一人员文档，使用版本条件原子更新。 */
public final class MongoDirectory implements DirectoryAdminStore, PositionWorkbenchStore {
  private final MongoCollection<Document> people;
  private final MongoCollection<Document> organizations;
  private final MongoCollection<Document> positions;

  public MongoDirectory(MongoDatabase database) {
    var primary =
        database
            .withReadPreference(ReadPreference.primary())
            .withWriteConcern(WriteConcern.MAJORITY);
    people = primary.getCollection("directory_people");
    organizations = primary.getCollection("directory_organizations");
    positions = primary.getCollection("directory_positions");
  }

  public void initializeIndexes() {
    organizations.createIndex(ascending("parentOrganizationId", "_id"));
    positions.createIndex(ascending("organizationId", "_id"));
    people.createIndex(ascending("profile.homeOrganizationId"));
    people.createIndex(ascending("appointments.organizationId"));
    // 人员及其任职历史按 MongoDB 内建的唯一 _id 索引读取。
  }

  @Override
  public Optional<Configuration> workbench(String positionId) {
    var row = positions.find(eq("_id", required(positionId))).projection(include("workbench")).first();
    if (row == null) throw new IllegalArgumentException("岗位不存在");
    return Optional.ofNullable(row.get("workbench", Document.class))
        .map(d -> new Configuration(d.getString("templateId"), d.getList("componentIds", String.class),
            d.getLong("version")));
  }

  @Override
  public void saveWorkbench(String positionId, long expectedVersion, Configuration replacement) {
    var previous = expectedVersion == 0 ? eq("workbench", null) : eq("workbench.version", expectedVersion);
    var row = new Document("templateId", replacement.templateId()).append("componentIds", replacement.componentIds())
        .append("version", replacement.version());
    if (positions.updateOne(and(eq("_id", required(positionId)), previous), set("workbench", row)).getMatchedCount() != 1)
      throw new IllegalStateException("岗位工作台配置已变更，请重新打开后保存");
  }

  public java.util.Optional<EmployeeProfile> findEmployeeProfile(String personId) {
    return java.util.Optional.ofNullable(
            people.find(eq("_id", personId)).projection(include("profile")).first())
        .map(EmployeeProfileBson::decode);
  }

  @Override
  public Optional<Instant> offboardingStartedAt(String personId) {
    return Optional.ofNullable(
            people.find(eq("_id", personId)).projection(include("offboardingStartedAt")).first())
        .map(d -> d.getString("offboardingStartedAt"))
        .map(Instant::parse);
  }

  @Override
  public boolean unavailableForWork(String personId) {
    return people.find(and(eq("_id", personId), or(com.mongodb.client.model.Filters.ne("offboardingStartedAt", null),
        eq("profile.employmentStatus", "LEFT")))).projection(include("_id")).first() != null;
  }

  @Override
  public void startOffboarding(String personId, Instant effectiveAt) {
    update(people, personId, set("offboardingStartedAt", effectiveAt.toString()), "人员不存在");
  }

  @Override
  public void finishOffboarding(String personId) {
    update(people, personId,
        combine(set("profile.employmentStatus", EmployeeProfile.EmploymentStatus.LEFT.name()),
            unset("offboardingStartedAt")),
        "人员不存在");
  }

  @Override
  public java.util.Optional<String> homeOrganizationOf(String personId) {
    return findEmployeeProfile(personId).map(EmployeeProfile::homeOrganizationId);
  }

  /** 管理端专用清单，读取字段限定为对外目录；不在业务 DirectoryQuery 上暴露全员枚举。 */
  public List<PersonHistory> allPeopleWithHistory() {
    return people
        .find()
        .projection(fields(include("displayName", "appointments"), EmployeeProfileBson.PROJECTION))
        .sort(ascending("_id"))
        .map(
            d -> {
              var id = d.getString("_id");
              var history =
                  d.getList("appointments", Document.class, List.of()).stream()
                      .map(row -> appointment(id, row))
                      .sorted(
                          Comparator.comparing(Appointment::effectiveFrom)
                              .thenComparing(Appointment::positionId))
                      .toList();
              return new PersonHistory(
                  new Person(id, d.getString("displayName")),
                  EmployeeProfileBson.decode(d),
                  history);
            })
        .into(new ArrayList<>());
  }

  public List<Organization> allOrganizations() {
    return organizations
        .find()
        .projection(include("displayName", "parentOrganizationId", "responsibilities", "managerPersonId"))
        .sort(ascending("_id"))
        .map(MongoDirectory::organization)
        .into(new ArrayList<>());
  }

  @Override
  public List<Assignee> availableAssignees(String employeeId, List<String> managedOrganizations, boolean companyWide) {
    Bson scope = companyWide ? new Document() : com.mongodb.client.model.Filters.or(
        eq("_id", employeeId), com.mongodb.client.model.Filters.in("profile.homeOrganizationId", managedOrganizations));
    return availableAssignees(scope);
  }

  @Override
  public List<Assignee> availableAssigneesByExactNameOrId(String literal) {
    return availableAssignees(or(eq("_id", literal), eq("displayName", literal)));
  }

  private List<Assignee> availableAssignees(Bson scope) {
    return people.find(com.mongodb.client.model.Filters.and(
            scope,
            eq("offboardingStartedAt", null),
            com.mongodb.client.model.Filters.ne("profile.employmentStatus", "LEFT")))
        .projection(include("displayName", "profile.homeOrganizationId"))
        .sort(com.mongodb.client.model.Sorts.ascending("displayName", "_id"))
        .map(d -> new Assignee(d.getString("_id"), d.getString("displayName"),
            d.getEmbedded(List.of("profile", "homeOrganizationId"), String.class)))
        .into(new ArrayList<>());
  }

  public List<Position> allPositions() {
    return positions
        .find()
        .projection(include("displayName", "organizationId", "standingTaskSopIds", "standingTaskSops"))
        .sort(ascending("_id"))
        .map(MongoDirectory::position)
        .into(new ArrayList<>());
  }

  @Override
  public Optional<Person> findPerson(String personId) {
    var document =
        people.find(eq("_id", required(personId))).projection(include("displayName")).first();
    return Optional.ofNullable(document)
        .map(d -> new Person(d.getString("_id"), d.getString("displayName")));
  }

  @Override
  public Optional<Organization> findOrganization(String organizationId) {
    return Optional.ofNullable(organizations.find(eq("_id", required(organizationId))).first())
        .map(MongoDirectory::organization);
  }

  @Override
  public Map<String, String> organizationNames(Collection<String> organizationIds) {
    return displayNames(organizations, organizationIds);
  }

  @Override
  public Map<String, String> personNames(Collection<String> personIds) {
    return displayNames(people, personIds);
  }

  private static Map<String, String> displayNames(MongoCollection<Document> collection, Collection<String> ids) {
    if (ids.isEmpty()) return Map.of();
    var names = new HashMap<String, String>();
    for (var row : collection.find(com.mongodb.client.model.Filters.in("_id", ids))
        .projection(include("displayName"))) {
      names.put(row.getString("_id"), row.getString("displayName"));
    }
    return names;
  }

  @Override
  public Optional<Position> findPosition(String positionId) {
    return Optional.ofNullable(positions.find(eq("_id", required(positionId))).first())
        .map(MongoDirectory::position);
  }

  @Override
  public List<Organization> childOrganizations(String parentOrganizationId) {
    return organizations
        .find(eq("parentOrganizationId", parentOrganizationId))
        .sort(ascending("_id"))
        .map(MongoDirectory::organization)
        .into(new ArrayList<>());
  }

  @Override
  public List<Position> positionsIn(String organizationId) {
    return positions
        .find(eq("organizationId", required(organizationId)))
        .sort(ascending("_id"))
        .map(MongoDirectory::position)
        .into(new ArrayList<>());
  }

  @Override
  public List<Appointment> appointmentHistory(String personId) {
    var person =
        people.find(eq("_id", required(personId))).projection(include("appointments")).first();
    if (person == null) return List.of();
    return person.getList("appointments", Document.class).stream()
        .map(period -> appointment(personId, period))
        .sorted(
            Comparator.comparing((Appointment item) -> item.effectiveFrom())
                .thenComparing(item -> item.positionId()))
        .toList();
  }

  @Override
  public List<Appointment> appointmentsAt(String personId, Instant at) {
    Objects.requireNonNull(at, "at");
    return appointmentHistory(personId).stream().filter(period -> period.effectiveAt(at)).toList();
  }

  @Override
  public List<Person> workingPeopleIn(String organizationId, Instant at, String query) {
    Bson matches = and(eq("appointments.organizationId", required(organizationId)),
        eq("offboardingStartedAt", null),
        com.mongodb.client.model.Filters.ne("profile.employmentStatus", "LEFT"));
    if (!query.isEmpty()) {
      var literal = java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(query),
          java.util.regex.Pattern.CASE_INSENSITIVE);
      matches = and(matches, or(com.mongodb.client.model.Filters.regex("_id", literal),
          com.mongodb.client.model.Filters.regex("displayName", literal)));
    }
    var result = new ArrayList<Person>();
    for (var row : assignmentRows(matches).sort(ascending("displayName", "_id"))) {
      var person = assignmentPerson(row, organizationId, at);
      if (person.available()) result.add(new Person(person.id(), person.displayName()));
    }
    return result;
  }

  @Override
  public Map<String, AssignmentPerson> assignmentPeople(String organizationId, Instant at, Collection<String> ids) {
    if (ids.isEmpty()) return Map.of();
    var result = new HashMap<String, AssignmentPerson>();
    for (var row : assignmentRows(com.mongodb.client.model.Filters.in("_id", ids))) {
      var person = assignmentPerson(row, organizationId, at);
      result.put(person.id(), person);
    }
    return result;
  }

  private com.mongodb.client.FindIterable<Document> assignmentRows(Bson filter) {
    return people.find(filter).projection(include("displayName", "appointments", "offboardingStartedAt",
        "profile.employmentStatus"));
  }

  @Override
  public List<PersonAppointments> personAppointments(Collection<String> personIds, Instant at) {
    if (personIds.isEmpty()) return List.of();
    return appointmentsMatching(com.mongodb.client.model.Filters.in("_id", personIds), at);
  }

  @Override
  public List<PersonAppointments> personAppointmentsByExactNameOrId(String query, Instant at) {
    if (query.isBlank()) return List.of();
    var literal = Pattern.compile("\\A" + Pattern.quote(query) + "\\z", Pattern.CASE_INSENSITIVE);
    return appointmentsMatching(or(com.mongodb.client.model.Filters.regex("_id", literal),
        com.mongodb.client.model.Filters.regex("displayName", literal)), at);
  }

  private List<PersonAppointments> appointmentsMatching(Bson filter, Instant at) {
    return assignmentRows(filter).map(row -> {
      var person = new Person(row.getString("_id"), row.getString("displayName"));
      return new PersonAppointments(person, currentWorkingAppointments(row, person.id(), at));
    }).into(new ArrayList<>());
  }

  private static List<Appointment> currentWorkingAppointments(Document row, String personId, Instant at) {
    if (row.get("offboardingStartedAt") != null
        || "LEFT".equals(row.getEmbedded(List.of("profile", "employmentStatus"), String.class))) return List.of();
    return row.getList("appointments", Document.class, List.of()).stream()
        .map(period -> appointment(personId, period)).filter(period -> period.effectiveAt(at)).toList();
  }

  private static AssignmentPerson assignmentPerson(Document row, String organizationId, Instant at) {
    var id = row.getString("_id");
    boolean available = currentWorkingAppointments(row, id, at).stream()
        .anyMatch(period -> organizationId.equals(period.organizationId()));
    return new AssignmentPerson(id, row.getString("displayName"), available);
  }

  @Override
  public void ensurePerson(String personId, String displayName, EmployeeProfile profile) {
    var identity = identity(personId, displayName);
    var initial = new Document("appointments", List.of()).append("appointmentsVersion", 0L);
    if (profile == null) {
      ensure(people, identity, initial);
    } else {
      initial.append("profile", EmployeeProfileBson.encode(profile));
      ensure(
          people,
          identity,
          initial,
          fields(include("displayName"), EmployeeProfileBson.PROJECTION),
          d ->
              displayName.equals(d.getString("displayName"))
                  && profile.equals(EmployeeProfileBson.decode(d)));
    }
  }

  @Override
  public void ensureOrganization(Organization organization) {
    var identity = identity(organization.id(), organization.displayName())
        .append("parentOrganizationId", organization.parentOrganizationId());
    ensure(
        organizations,
        identity,
        new Document("responsibilities", organization.responsibilities())
            .append("managerPersonId", organization.managerPersonId()),
        include("displayName", "parentOrganizationId", "responsibilities", "managerPersonId"),
        existing -> organization.displayName().equals(existing.getString("displayName"))
            && java.util.Objects.equals(organization.parentOrganizationId(), existing.getString("parentOrganizationId"))
            && (organization.responsibilities() == null
                || organization.responsibilities().equals(existing.getString("responsibilities")))
            && (organization.managerPersonId() == null
                || organization.managerPersonId().equals(existing.getString("managerPersonId"))));
  }

  @Override
  public void ensurePosition(String positionId, String displayName, String organizationId) {

    ensure(
        positions,
        identity(positionId, displayName).append("organizationId", organizationId),
        new Document("standingTaskSopIds", List.of()));
  }

  @Override
  public void changeStandingSop(String positionId, StandingSop binding, boolean bind) {
    var entry = new Document("sopId", binding.sopId()).append("version", binding.version());
    var update = bind ? com.mongodb.client.model.Updates.addToSet("standingTaskSops", entry)
        : com.mongodb.client.model.Updates.pull("standingTaskSops", entry);
    if (positions.updateOne(eq("_id", required(positionId)), update).getMatchedCount() == 0)
      throw new IllegalArgumentException("岗位不存在");
  }

  @Override
  public void replaceStandingTaskSops(
      String positionId, Set<String> expected, Set<String> replacement) {
    var id = eq("_id", required(positionId));
    var desired = orderedIds(replacement);
    var result =
        positions.updateOne(
            and(id, eq("standingTaskSopIds", orderedIds(expected))),
            set("standingTaskSopIds", desired));
    if (result.getMatchedCount() == 0) {
      var current =
          findPosition(positionId).orElseThrow(() -> new IllegalArgumentException("岗位不存在"));
      if (!current.standingTaskSopIds().equals(replacement))
        throw new IllegalStateException("岗位的常驻任务绑定已改变");
    }
  }

  @Override
  public void updateOrganization(Organization organization) {
    update(
        organizations,
        organization.id(),
        combine(
            set("displayName", organization.displayName()),
            set("parentOrganizationId", organization.parentOrganizationId()),
            set("responsibilities", organization.responsibilities()),
            set("managerPersonId", organization.managerPersonId())),
        "部门不存在");
  }

  @Override
  public void updatePosition(String id, String name, String org) {
    update(positions, id, combine(set("displayName", name), set("organizationId", org)), "岗位不存在");
  }

  @Override
  public void updatePerson(String id, String name, EmployeeProfile profile) {
    var updates = new ArrayList<Bson>();
    updates.add(set("displayName", name));
    if (profile != null) updates.addAll(EmployeeProfileBson.changes(profile));
    update(people, id, combine(updates), "人员不存在");
  }

  private static void update(
      MongoCollection<Document> collection, String id, Bson values, String missing) {
    if (collection.updateOne(eq("_id", id), values).getMatchedCount() == 0)
      throw new IllegalArgumentException(missing);
  }

  @Override
  public boolean hasHomeOrganization(String id) {
    return people.find(eq("profile.homeOrganizationId", id)).projection(include("_id")).first()
        != null;
  }

  @Override
  public boolean managesOrganization(String personId) {
    return organizations.find(eq("managerPersonId", personId)).projection(include("_id")).first()
        != null;
  }

  @Override
  public boolean hasOrganizationHistory(String id) {
    return references("organizationId", id);
  }

  @Override
  public boolean hasPositionHistory(String id) {
    return references("positionId", id);
  }

  private boolean references(String field, String id) {
    return people
            .find(
                or(
                    eq("appointments." + field, id),
                    eq("appointmentRevisions.before." + field, id),
                    eq("appointmentRevisions.after." + field, id)))
            .projection(include("_id"))
            .first()
        != null;
  }

  @Override
  public boolean hasPersonHistory(String id) {
    return people
            .find(
                and(
                    eq("_id", id),
                    or(
                        com.mongodb.client.model.Filters.exists("appointments.0"),
                        com.mongodb.client.model.Filters.exists("appointmentRevisions.0"))))
            .projection(include("_id"))
            .first()
        != null;
  }

  @Override
  public List<Appointment> periodsForPosition(String id) {
    var periods = new ArrayList<Appointment>();
    for (var d :
        people.find(eq("appointments.positionId", id)).projection(include("appointments"))) {
      for (var row : d.getList("appointments", Document.class, List.of())) {
        if (id.equals(row.getString("positionId")))
          periods.add(appointment(d.getString("_id"), row));
      }
    }
    return periods;
  }

  @Override
  public void deleteOrganization(String id) {
    delete(organizations, id, "部门不存在");
  }

  @Override
  public void deletePosition(String id) {
    delete(positions, id, "岗位不存在");
  }

  @Override
  public void deletePerson(String id) {
    delete(people, id, "人员不存在");
  }

  private static void delete(MongoCollection<Document> collection, String id, String missing) {
    if (collection.deleteOne(eq("_id", id)).getDeletedCount() == 0)
      throw new IllegalArgumentException(missing);
  }

  @Override
  public Roster roster(String personId) {
    var d =
        people
            .find(eq("_id", personId))
            .projection(include("appointments", "appointmentsVersion"))
            .first();
    if (d == null) throw new IllegalArgumentException("人员不存在");
    var periods =
        d.getList("appointments", Document.class, List.of()).stream()
            .map(row -> appointment(personId, row))
            .toList();
    return new Roster(personId, d.getLong("appointmentsVersion"), periods);
  }

  @Override
  public void saveRoster(Roster expected, List<Appointment> replacement, Revision revision) {
    var updates = new ArrayList<Bson>();
    updates.add(set("appointments", replacement.stream().map(MongoDirectory::toPeriod).toList()));
    updates.add(inc("appointmentsVersion", 1L));
    if (revision != null) {
      updates.add(
          push(
              "appointmentRevisions",
              new Document("actorId", revision.actorId())
                  .append("recordedAt", revision.recordedAt().toString())
                  .append("before", toPeriod(revision.before()))
                  .append("after", revision.after() == null ? null : toPeriod(revision.after()))));
    }
    if (people
            .updateOne(
                and(eq("_id", expected.personId()), eq("appointmentsVersion", expected.version())),
                combine(updates))
            .getMatchedCount()
        == 0) throw new IllegalStateException("任职记录已改变，请刷新");
  }

  private static Document toPeriod(Appointment a) {
    var doc =
        new Document("positionId", a.positionId())
            .append("organizationId", a.organizationId())
            .append("from", a.effectiveFrom().toString());
    if (a.effectiveUntil() != null) doc.append("until", a.effectiveUntil().toString());
    return doc;
  }

  private static Document identity(String id, String displayName) {
    return new Document("_id", required(id)).append("displayName", required(displayName));
  }

  private static void ensure(
      MongoCollection<Document> collection, Document immutable, Document initial) {
    ensure(
        collection,
        immutable,
        initial,
        include(List.copyOf(immutable.keySet())),
        immutable::equals);
  }

  private static void ensure(
      MongoCollection<Document> collection,
      Document immutable,
      Document initial,
      Bson projection,
      Predicate<Document> sameDetails) {
    var document = new Document(immutable);
    document.putAll(initial);
    try {
      collection.insertOne(document);
    } catch (MongoWriteException e) {
      if (e.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw e;
      var existing =
          collection.find(eq("_id", immutable.getString("_id"))).projection(projection).first();
      if (existing == null || !sameDetails.test(existing))
        throw new IllegalStateException("目录标识已绑定其他内容", e);
    }
  }

  private static String required(String text) {
    if (text == null || text.isBlank()) throw new IllegalArgumentException("目录标识与名称须有内容");
    return text;
  }

  private static List<String> orderedIds(Set<String> ids) {
    return ids.stream().map(MongoDirectory::required).sorted().toList();
  }

  private static Organization organization(Document document) {
    return new Organization(
        document.getString("_id"),
        document.getString("displayName"),
        document.getString("parentOrganizationId"),
        document.getString("responsibilities"),
        document.getString("managerPersonId"));
  }

  private static Position position(Document document) {
    return new Position(
        document.getString("_id"),
        document.getString("displayName"),
        document.getString("organizationId"),
        Set.copyOf(document.getList("standingTaskSopIds", String.class, List.of())),
        document.getList("standingTaskSops", Document.class, List.of()).stream()
            .map(entry -> new StandingSop(entry.getString("sopId"), entry.getInteger("version")))
            .sorted(Comparator.comparing(StandingSop::sopId).thenComparingInt(StandingSop::version))
            .toList());
  }

  private static Appointment appointment(String personId, Document period) {
    String until = period.getString("until");
    return new Appointment(
        personId,
        period.getString("organizationId"),
        period.getString("positionId"),
        Instant.parse(period.getString("from")),
        until == null ? null : Instant.parse(until));
  }
}
