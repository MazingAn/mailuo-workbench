package mailuo.workbench.business.contracts.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.port.out.ContractIntakeDraftStore;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import org.bson.Document;
import org.bson.conversions.Bson;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class MongoContractIntakeDrafts implements ContractIntakeDraftStore {
  private final MongoCollection<Document> drafts;
  private final JsonMapper json;

  public MongoContractIntakeDrafts(MongoDatabase db, JsonMapper json) {
    drafts = db.getCollection("contract_intake_drafts")
        .withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    drafts.createIndex(Indexes.compoundIndex(Indexes.ascending("owner", "open"), Indexes.descending("updated")));
    this.json = json;
  }

  @Override public void insert(String owner, Draft draft) {
    var row = new Document("_id", draft.id().toString()).append("owner", owner)
        .append("filename", draft.filename()).append("version", 0L).append("open", true)
        .append("updated", new Date());
    if (draft.original() != null) row.append("digest", draft.original().sha256()).append("size", draft.original().size());
    drafts.insertOne(row);
  }

  @Override public Optional<Draft> find(String owner, UUID id) {
    return Optional.ofNullable(drafts.find(owned(owner, id)).first()).map(row -> {
      var fields = row.getString("fields");
      var registered = row.getString("registered");
      return new Draft(id, row.getString("filename"), row.getLong("version"),
          row.getString("digest") == null ? null : new OriginalBlob(row.getString("digest"), row.getLong("size")), fields == null ? null : json.readTree(fields),
          registered == null ? null : json.readValue(registered, ContractRecord.class));
    });
  }

  @Override public List<Summary> recent(String owner, boolean includeRegistered, int offset) {
    var owned = eq("owner", owner);
    return drafts.find(includeRegistered ? owned : and(owned, eq("open", true)))
        .projection(Projections.include("_id", "filename", "title", "open", "updated", "registered"))
        .sort(Indexes.descending("updated", "_id")).skip(offset).limit(30)
        .map(row -> new Summary(UUID.fromString(row.getString("_id")), row.getString("filename"),
            row.getString("registered") == null ? row.getString("title") : json.readValue(row.getString("registered"), ContractRecord.class).title(),
            Boolean.FALSE.equals(row.getBoolean("open")), row.getDate("updated") == null ? null : row.getDate("updated").toInstant()))
        .into(new java.util.ArrayList<>());
  }

  @Override public boolean save(String owner, UUID id, long expected, JsonNode fields) {
    return drafts.updateOne(and(owned(owner, id), eq("open", true), eq("version", expected)), combine(
        set("fields", json.writeValueAsString(fields)), set("title", fields.path("review").path("title").asText("")),
        set("updated", new Date()), inc("version", 1L))).getMatchedCount() == 1;
  }

  @Override public void finish(String owner, UUID id, ContractRecord record) {
    drafts.updateOne(and(owned(owner, id), eq("open", true)), combine(
        set("open", false), set("registered", json.writeValueAsString(record)), set("contractId", record.id()), set("updated", new Date())));
  }

  @Override public boolean attachOriginal(String owner, UUID id, long version, String filename, OriginalBlob original) {
    return drafts.updateOne(and(owned(owner, id), eq("open", true), eq("version", version), eq("digest", null)), combine(
        set("filename", filename), set("digest", original.sha256()), set("size", original.size()),
        inc("version", 1L), set("updated", new Date()))).getMatchedCount() == 1;
  }

  private static Bson owned(String owner, UUID id) { return and(eq("_id", id.toString()), eq("owner", owner)); }
}
