package mailuo.workbench.business.office.adapter.out.mongo;

import static com.mongodb.client.model.Filters.eq;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.UpdateOptions;
import java.util.Optional;
import mailuo.workbench.business.office.api.OfficeRequest.Details;
import mailuo.workbench.business.office.port.out.OfficeRequestStore;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;

public final class MongoOfficeRequestStore implements OfficeRequestStore {
  private final MongoCollection<Document> collection;
  private final JsonMapper json;
  public MongoOfficeRequestStore(MongoDatabase database, JsonMapper json) {
    collection = database.getCollection("employee_office_requests").withReadPreference(ReadPreference.primary())
        .withWriteConcern(WriteConcern.MAJORITY);
    this.json = json;
  }
  @Override public Submission put(Submission submission) {
    var fields = new Document("employeeId", submission.employeeId())
        .append("details", Document.parse(json.writeValueAsString(submission.details())))
        .append("filename", submission.filename());
    if (submission.original() != null)
      fields.append("sha256", submission.original().sha256()).append("size", submission.original().size());
    collection.updateOne(eq("_id", submission.id()), new Document("$setOnInsert", fields), new UpdateOptions().upsert(true));
    var stored = find(submission.id()).orElseThrow();
    if (!stored.equals(submission)) throw new IllegalStateException("申请标识已用于不同材料");
    return stored;
  }
  @Override public Optional<Submission> find(String id) {
    return Optional.ofNullable(collection.find(eq("_id", id)).first()).map(doc ->
        new Submission(id, doc.getString("employeeId"), json.readValue(doc.get("details", Document.class).toJson(), Details.class),
            doc.getString("filename"), doc.getString("sha256") == null ? null : new OriginalBlob(doc.getString("sha256"), doc.getLong("size"))));
  }
}
