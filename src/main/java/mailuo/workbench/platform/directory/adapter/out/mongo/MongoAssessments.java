package mailuo.workbench.platform.directory.adapter.out.mongo;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Indexes.descending;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.util.*;
import java.util.Date;
import mailuo.workbench.platform.directory.domain.EmployeeAssessment;
import mailuo.workbench.platform.directory.port.out.AssessmentStore;
import org.bson.Document;

public final class MongoAssessments implements AssessmentStore {
  private final MongoCollection<Document> records;

  public MongoAssessments(MongoDatabase db) {
    records =
        db.getCollection("directory_assessments")
            .withReadPreference(com.mongodb.ReadPreference.primary())
            .withWriteConcern(com.mongodb.WriteConcern.MAJORITY);
    records.createIndex(
        com.mongodb.client.model.Indexes.compoundIndex(
            com.mongodb.client.model.Indexes.ascending("personId"), descending("assessedAt")));
  }

  public void record(EmployeeAssessment a) {
    records.insertOne(
        new Document("_id", a.id().toString())
            .append("personId", a.personId())
            .append("instrument", a.instrument())
            .append("instrumentVersion", a.instrumentVersion())
            .append("assessedAt", Date.from(a.assessedAt()))
            .append("result", a.result())
            .append("reportRef", a.reportRef())
            .append("consentRef", a.consentRef())
            .append("recordedBy", a.recordedBy())
            .append("recordedAt", Date.from(a.recordedAt())));
  }

  public List<EmployeeAssessment> forPerson(String id) {
    return records
        .find(eq("personId", id))
        .sort(descending("assessedAt"))
        .map(
            d ->
                new EmployeeAssessment(
                    UUID.fromString(d.getString("_id")),
                    id,
                    d.getString("instrument"),
                    d.getString("instrumentVersion"),
                    d.getDate("assessedAt").toInstant(),
                    d.getString("result"),
                    d.getString("reportRef"),
                    d.getString("consentRef"),
                    d.getString("recordedBy"),
                    d.getDate("recordedAt").toInstant()))
        .into(new ArrayList<>());
  }
}
