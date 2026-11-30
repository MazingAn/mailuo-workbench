package mailuo.workbench.business.crm.adapter.out.mongo;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.exists;
import static com.mongodb.client.model.Filters.in;
import static com.mongodb.client.model.Filters.or;
import static com.mongodb.client.model.Filters.regex;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Aggregates.*;
import static com.mongodb.client.model.Projections.include;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import mailuo.workbench.business.crm.api.CustomerGraph.EdgeType;
import mailuo.workbench.business.crm.port.out.CustomerRelationshipStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import org.bson.conversions.Bson;

public final class MongoCustomerRelationships implements CustomerRelationshipStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> relationships;

  public MongoCustomerRelationships(MongoDatabase db) {
    relationships = db.getCollection("crm_customer_relationships")
        .withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    relationships.createIndex(ascending("edges.personId"));
  }

  @Override
  public People get(String customerId) {
    var row = relationships.find(eq("_id", customerId)).first();
    if (row == null) return new People(0L, List.of());
    return new People(row.getLong("version"), row.getList("edges", Document.class).stream()
        .map(e -> new PersonEdge(EdgeType.valueOf(e.getString("type")), e.getString("personId")))
        .toList());
  }

  @Override
  public List<AssignedCustomer> assignedTo(String personId, String exactCustomerId, String query, int offset, int limit) {
    Bson assigned = eq("edges.personId", personId);
    if (exactCustomerId != null) assigned = and(assigned, eq("_id", exactCustomerId));
    Bson active = and(eq("deletedAt", null), eq("enabled", true));
    if (!query.isEmpty()) {
      var literal = Pattern.compile(Pattern.quote(query), Pattern.CASE_INSENSITIVE);
      active = and(active, or(regex("_id", literal), regex("name", literal)));
    }
    var card = new Document("from", "directory_customers").append("localField", "_id")
        .append("foreignField", "_id").append("as", "customer")
        .append("pipeline", List.of(match(active), project(include("name", "organizationId"))));
    var pipeline = List.of(match(assigned), unwind("$edges"),
        match(and(eq("edges.personId", personId), in("edges.type", "OWNER", "COLLABORATOR"))),
        new Document("$lookup", card), unwind("$customer"), sort(ascending("customer.name", "_id")),
        skip(offset), limit(limit), project(new Document("name", "$customer.name")
            .append("role", "$edges.type").append("organizationId", "$customer.organizationId")));
    return relationships.aggregate(pipeline).map(row -> new AssignedCustomer(row.getString("_id"), row.getString("name"),
        EdgeType.valueOf(row.getString("role")), row.getString("organizationId"))).into(new ArrayList<>());
  }

  @Override
  public void replace(String customerId, long expected, List<PersonEdge> people) {
    var row = new Document("_id", customerId).append("version", expected + 1)
        .append("edges", people.stream().map(edge -> new Document("type", edge.type().name())
            .append("personId", edge.personId())).toList());
    if (expected == 0) {
      try {
        relationships.insertOne(row);
      } catch (MongoWriteException e) {
        if (e.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw e;
        throw new IllegalStateException("客户关系已改变，请刷新", e);
      }
    } else if (relationships.replaceOne(and(eq("_id", customerId), eq("version", expected)), row)
        .getMatchedCount() == 0) {
      throw new IllegalStateException("客户关系已改变，请刷新");
    }
  }

  @Override
  public boolean hasPeople(String customerId) {
    return relationships.find(and(eq("_id", customerId), exists("edges.0")))
        .projection(include("_id")).first() != null;
  }

  @Override
  public void checkPersonDeletion(String personId) {
    if (relationships.find(eq("edges.personId", personId)).projection(include("_id")).first() != null)
      throw new IllegalStateException("人员仍负责或协作维护客户，请先调整客户关系");
  }

  @Override
  public void checkOrganizationDeletion(String organizationId) {
    // 部门由客户主档持有，删除保护由客户主档检查。
  }
}
