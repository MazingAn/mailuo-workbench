package mailuo.workbench.business.crm.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.ReturnDocument;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import mailuo.workbench.business.crm.port.out.CustomerStore;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import org.bson.conversions.Bson;

/** 继续使用已有客户主档；缺少 deletedAt 的历史档案也是在用档案。 */
public final class MongoCustomers implements CustomerStore, DirectoryReferenceGuard {
  private static final Bson ACTIVE = eq("deletedAt", null);
  private static final Bson PERSON = eq("type", CustomerCard.Type.PERSON.name());
  private static final Bson COMPANY = or(eq("type", CustomerCard.Type.COMPANY.name()), eq("type", null));
  private static final Pattern AUTOMATIC_KEY = Pattern.compile(
      "^(?:import-)?[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", Pattern.CASE_INSENSITIVE);
  private static final String NUMBER = "customerNumber";
  private static final Bson UNNUMBERED = exists(NUMBER, false);
  private static final com.mongodb.client.model.Collation NAME_COLLATION = com.mongodb.client.model.Collation.builder()
      .locale("en").collationStrength(com.mongodb.client.model.CollationStrength.SECONDARY).build();
  private final MongoCollection<Document> customers;
  private final MongoCollection<Document> sequences;

  public MongoCustomers(MongoDatabase database) {
    customers = database.withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY)
        .getCollection("directory_customers");
    sequences = database.withWriteConcern(WriteConcern.MAJORITY).getCollection("crm_customer_number_sequences");
    customers.createIndex(Indexes.ascending("organizationId", "name", "_id"));
    customers.createIndex(Indexes.ascending("companyId", "organizationId", "name", "_id"));
    customers.createIndex(Indexes.ascending("organizationId", "nameKey"));
    customers.createIndex(Indexes.ascending("organizationId", "aliasKeys"));
    customers.createIndex(Indexes.ascending("creation.key"), new IndexOptions().unique(true).sparse(true));
    customers.createIndex(Indexes.ascending(NUMBER), new IndexOptions().unique(true).sparse(true));
    customers.createIndex(Indexes.ascending("name"), new IndexOptions().name("exact_name_ci").collation(NAME_COLLATION));
    customers.createIndex(Indexes.ascending(NUMBER), new IndexOptions().name("exact_number_ci").collation(NAME_COLLATION));
    numberExistingCustomers();
  }

  @Override
  public Optional<CustomerCard> findActive(String id) {
    return Optional.ofNullable(customers.find(and(ACTIVE, eq("_id", id))).first()).map(MongoCustomers::card);
  }

  @Override
  public Optional<CustomerCard> findActiveByNumber(String number) {
    return Optional.ofNullable(customers.find(and(ACTIVE, eq(NUMBER, number))).first()).map(MongoCustomers::card);
  }

  @Override public List<NamedCustomer> activeNames(Set<String> ids) {
    return customers.find(and(ACTIVE, in("_id", ids))).projection(Projections.include("name", "organizationId", "type"))
        .map(row -> new NamedCustomer(row.getString("_id"), row.getString("name"), row.getString("organizationId"),
            CustomerCard.Type.valueOf(row.get("type", CustomerCard.Type.COMPANY.name())))).into(new ArrayList<>());
  }

  @Override public List<CustomerCard> exact(Scopes scopes, List<String> terms, int limit) {
    var scope = or(and(PERSON, in("organizationId", scopes.people())), and(COMPANY, in("organizationId", scopes.companies())));
    return customers.find(and(ACTIVE, scope, or(in("name", terms), in(NUMBER, terms))))
        .collation(NAME_COLLATION).limit(limit).map(MongoCustomers::card).into(new ArrayList<>());
  }

  @Override public List<CustomerCard> exactIdentities(Scopes scopes, String term, int limit) {
    var scope = or(and(PERSON, in("organizationId", scopes.people())), and(COMPANY, in("organizationId", scopes.companies())));
    var key = CustomerCard.lookupKey(term);
    var identities = or(eq("_id", term),eq(NUMBER, term),eq("nameKey", key),eq("name", term),
        and(COMPANY, or(eq("aliasKeys", key),eq("aliases", term))));
    return customers.find(and(ACTIVE, scope, identities)).collation(NAME_COLLATION)
        .sort(Indexes.ascending("name","_id")).limit(limit).map(MongoCustomers::card).into(new ArrayList<>());
  }

  @Override public boolean uniqueAffiliatedName(String companyId, String name, String expectedId) {
    var match = or(eq("nameKey", CustomerCard.lookupKey(name)), eq("name", name));
    var ids = customers.find(and(ACTIVE, PERSON, eq("companyId", companyId), match)).collation(NAME_COLLATION)
        .projection(Projections.include("_id")).limit(2).map(row -> row.getString("_id")).into(new ArrayList<>());
    return ids.equals(List.of(expectedId));
  }

  @Override
  public List<CustomerCard> search(Scopes scopes, Search search, int offset, int limit) {
    if (scopes.people().isEmpty() && scopes.companies().isEmpty()) return List.of();
    var filters = new ArrayList<Bson>(List.of(ACTIVE, or(and(PERSON, in("organizationId", scopes.people())),
        and(COMPANY, in("organizationId", scopes.companies())))));
    if (search.type() != null) filters.add(search.type() == CustomerCard.Type.COMPANY ? COMPANY : PERSON);
    if (search.companyId() != null) filters.add(eq("companyId", search.companyId()));
    if (search.enabledOnly()) filters.add(eq("enabled", true));
    if (!search.query().isEmpty()) {
      var text = Pattern.compile(Pattern.quote(search.query()), Pattern.CASE_INSENSITIVE);
      var terms = new ArrayList<Bson>(List.of(regex("_id", text), regex(NUMBER, text), regex("name", text), regex("phone", text),
          regex("email", text), regex("contactName", text), regex("aliases", text)));
      var key = CustomerCard.lookupKey(search.query());
      if (!key.isEmpty()) {
        var literal = Pattern.compile(Pattern.quote(key));
        terms.add(regex("aliasKeys", literal));
        terms.add(regex("nameKey", literal));
      }
      filters.add(or(terms));
    }
    return customers.find(and(filters)).sort(new Document("name", 1).append("_id", 1))
        .skip(offset).limit(limit).map(MongoCustomers::card).into(new ArrayList<>());
  }

  @Override
  public List<CustomerCard> matchCompanies(Set<String> organizations, String query, int limit) {
    var key = CustomerCard.lookupKey(query);
    if (organizations.isEmpty() || key.isEmpty()) return List.of();
    var rawName = Pattern.compile("^" + Pattern.quote(query) + "$", Pattern.CASE_INSENSITIVE);
    var candidates = or(eq("_id", query), regex(NUMBER, rawName), eq("nameKey", key), eq("aliasKeys", key),
        and(eq("nameKey", null), regex("name", rawName)));
    return customers.find(and(ACTIVE, COMPANY, eq("enabled", true), in("organizationId", organizations), candidates))
        .sort(Indexes.ascending("name", "_id")).limit(limit).map(MongoCustomers::card).into(new ArrayList<>());
  }

  @Override
  public void forEachCompanyName(Set<String> organizations,
      java.util.function.Consumer<mailuo.workbench.business.crm.api.CustomerDirectory.CompanyMatch> action) {
    if (organizations.isEmpty()) return;
    customers.find(and(ACTIVE, COMPANY, eq("enabled", true), in("organizationId", organizations)))
        .projection(Projections.include("_id", "name", "aliases")).batchSize(256).forEach(row ->
            action.accept(new mailuo.workbench.business.crm.api.CustomerDirectory.CompanyMatch(
                row.getString("_id"), row.getString("name"), row.getList("aliases", String.class, List.of()))));
  }

  @Override
  public boolean idInUse(String id) {
    return customers.find(or(eq("_id", id), eq(NUMBER, id))).projection(Projections.include("_id")).first() != null;
  }

  @Override
  public Map<String, String> companyNames(Set<String> organizations, Set<String> ids) {
    if (organizations.isEmpty() || ids.isEmpty()) return Map.of();
    var names = new HashMap<String, String>();
    customers.find(and(ACTIVE, COMPANY, in("organizationId", organizations), in("_id", ids)))
        .projection(Projections.include("_id", "name"))
        .forEach(row -> names.put(row.getString("_id"), row.getString("name")));
    return Map.copyOf(names);
  }

  @Override
  public boolean hasAffiliatedPeople(String companyId) {
    return customers.find(and(ACTIVE, eq("companyId", companyId)))
        .projection(Projections.include("_id")).first() != null;
  }

  @Override
  public Optional<Creation> findCreation(String operationKey, String employeeId, CustomerCard requested) {
    var row = customers.find(eq("creation.key", operationKey))
        .projection(Projections.include("creation", "organizationId", NUMBER)).first();
    if (row == null) return Optional.empty();
    var creation = row.get("creation", Document.class);
    var saved = creation.get("saved", Document.class);
    if (!employeeId.equals(creation.getString("employeeId")) || !card(firstVersion(requested)).equals(card(saved)))
      throw new IllegalStateException("客户建档操作键已用于其他申请");
    return Optional.of(new Creation(card(new Document(saved).append(NUMBER, row.getString(NUMBER))),
        row.getString("organizationId")));
  }

  private static Document firstVersion(CustomerCard card) {
    return fields(card).append("_id", card.id()).append("version", 1L);
  }

  @Override
  public Creation insert(CustomerCard card, String operationKey, String employeeId) {
    boolean automatic = AUTOMATIC_KEY.matcher(card.id()).matches();
    while (true) {
      var number = automatic ? nextNumber(card.type()) : card.id();
      var row = firstVersion(card).append(NUMBER, number);
      if (operationKey != null) row.append("creation", new Document("key", operationKey)
          .append("employeeId", employeeId).append("saved", firstVersion(card)));
      try {
        customers.insertOne(row);
        return new Creation(card(row), card.organizationId());
      } catch (MongoWriteException conflict) {
        if (conflict.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw conflict;
        if (operationKey != null) {
          var existing = findCreation(operationKey, employeeId, card);
          if (existing.isPresent()) return existing.get();
        }
        if (!automatic || !idInUse(number) || idInUse(card.id()))
          throw new IllegalStateException("客户编号已使用，请换一个编号", conflict);
      }
    }
  }

  private void numberExistingCustomers() {
    try (var rows = customers.find(and(UNNUMBERED, regex("_id", AUTOMATIC_KEY)))
        .projection(Projections.include("_id", "type")).sort(Indexes.ascending("_id")).iterator()) {
      while (rows.hasNext()) {
        var row = rows.next();
        var type = CustomerCard.Type.PERSON.name().equals(row.getString("type"))
            ? CustomerCard.Type.PERSON : CustomerCard.Type.COMPANY;
        var filter = and(eq("_id", row.getString("_id")), UNNUMBERED);
        while (true) {
          var number = nextNumber(type);
          try {
            customers.updateOne(filter, new Document("$set", new Document(NUMBER, number)));
            break;
          } catch (MongoWriteException conflict) {
            if (conflict.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw conflict;
          }
        }
      }
    }
  }

  private String nextNumber(CustomerCard.Type type) {
    var prefix = type == CustomerCard.Type.PERSON ? "P-" : "C-";
    String number;
    do {
      var sequence = sequences.findOneAndUpdate(eq("_id", type.name()),
          new Document("$inc", new Document("value", 1L)),
          new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER));
      number = prefix + String.format(Locale.ROOT, "%06d", sequence.getLong("value"));
    } while (idInUse(number));
    return number;
  }

  @Override
  public CustomerCard update(CustomerCard card) {
    var saved = customers.findOneAndUpdate(and(ACTIVE, eq("_id", card.id()), eq("version", card.version())),
        new Document("$set", fields(card)).append("$inc", new Document("version", 1L)),
        new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
    if (saved == null) throw changed();
    return card(saved);
  }

  @Override
  public void delete(String id, long version, Instant deletedAt) {
    var result = customers.updateOne(and(ACTIVE, eq("_id", id), eq("version", version)),
        new Document("$set", new Document("deletedAt", Date.from(deletedAt)))
            .append("$inc", new Document("version", 1L)));
    if (result.getMatchedCount() != 1) throw changed();
  }

  private static IllegalStateException changed() {
    return new IllegalStateException("客户资料已改变，请刷新后重试");
  }

  private static Document fields(CustomerCard card) {
    var aliases = card.aliases() == null ? List.<String>of() : card.aliases();
    var rating = card.rating();
    return new Document("name", card.name()).append("organizationId", card.organizationId())
        .append("categoryId", card.categoryId()).append("contactName", card.contactName())
        .append("phone", card.phone()).append("email", card.email()).append("notes", card.notes())
        .append("enabled", card.enabled()).append("type", card.type().name()).append("companyId", card.companyId())
        .append("aliases", aliases).append("nameKey", CustomerCard.lookupKey(card.name()))
        .append("aliasKeys", aliases.stream().map(CustomerCard::lookupKey).toList())
        .append("rating", rating == null || rating.stars() == null ? null
            : new Document("stars", rating.stars()).append("reason", rating.reason()));
  }

  private static CustomerCard card(Document row) {
    var type = row.getString("type");
    var rating = row.get("rating", Document.class);
    return new CustomerCard(row.getString("_id"), row.getString("name"), row.getString("organizationId"),
        row.getString("categoryId"), row.getString("contactName"), row.getString("phone"),
        row.getString("email"), row.getString("notes"), row.getBoolean("enabled"),
        row.get("version", Number.class).longValue(), type == null ? null : CustomerCard.Type.valueOf(type),
        row.getString("companyId"), row.getList("aliases", String.class, List.of()),
        rating == null ? null : new CustomerCard.Rating(rating.getInteger("stars"), rating.getString("reason")),
        Objects.requireNonNullElse(row.getString(NUMBER), row.getString("_id")));
  }

  @Override
  public void checkPersonDeletion(String personId) {}

  @Override
  public void checkOrganizationDeletion(String organizationId) {
    if (customers.find(and(ACTIVE, eq("organizationId", organizationId))).projection(Projections.include("_id"))
        .first() != null) throw new IllegalStateException("部门仍有关联客户，请先移交客户资料");
  }
}
