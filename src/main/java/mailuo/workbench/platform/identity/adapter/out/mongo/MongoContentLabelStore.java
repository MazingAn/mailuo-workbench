package mailuo.workbench.platform.identity.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Projections;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import mailuo.workbench.platform.identity.api.IdentityReferences;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.domain.ContentLabelGrant;
import mailuo.workbench.platform.identity.domain.ContentLabelGrant.SubjectType;
import mailuo.workbench.platform.identity.port.out.ContentLabelStore;
import org.bson.Document;

public final class MongoContentLabelStore implements ContentLabelStore, IdentityReferences {
  private final MongoCollection<Document> grants;

  public MongoContentLabelStore(MongoDatabase database) {
    grants = database.getCollection("identity_content_label_grants")
        .withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
  }

  private static String key(SubjectType type, String subjectId) {
    return type.name() + ":" + subjectId;
  }

  private static EnumSet<ContentLabel> labels(Document doc) {
    var result = EnumSet.noneOf(ContentLabel.class);
    for (String label : doc.getList("labels", String.class)) result.add(ContentLabel.valueOf(label));
    return result;
  }

  @Override
  public ContentLabelGrant find(SubjectType type, String subjectId) {
    var doc = grants.find(eq("_id", key(type, subjectId))).first();
    if (doc == null) return new ContentLabelGrant(type, subjectId, 0, Set.of());
    return new ContentLabelGrant(type, subjectId, doc.getLong("version"), labels(doc));
  }

  @Override
  public ContentLabelGrant replace(ContentLabelGrant request) {
    String id = key(request.subjectType(), request.subjectId());
    var saved = new ContentLabelGrant(request.subjectType(), request.subjectId(),
        request.version() + 1, request.labels());
    var doc = new Document("_id", id).append("version", saved.version())
        .append("labels", saved.labels().stream().map(Enum::name).toList());
    if (request.version() == 0) {
      try {
        grants.insertOne(doc);
      } catch (MongoWriteException failure) {
        if (failure.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw failure;
        throw new IllegalStateException("内容标签授权已改变，请刷新后重试", failure);
      }
    } else if (grants.replaceOne(and(eq("_id", id), eq("version", request.version())), doc)
        .getMatchedCount() == 0) {
      throw new IllegalStateException("内容标签授权已改变，请刷新后重试");
    }
    return saved;
  }

  @Override
  public Set<ContentLabel> grantedTo(String personId, Set<String> departmentIds) {
    var keys = new ArrayList<String>();
    keys.add(key(SubjectType.PERSON, personId));
    for (String id : departmentIds) keys.add(key(SubjectType.DEPARTMENT, id));
    var result = EnumSet.noneOf(ContentLabel.class);
    for (var doc : grants.find(in("_id", keys)).projection(Projections.include("labels")))
      result.addAll(labels(doc));
    return Collections.unmodifiableSet(result);
  }

  @Override
  public void checkPersonDeletion(String personId) {
    requireCleared(SubjectType.PERSON, personId);
  }

  @Override
  public void checkOrganizationDeletion(String organizationId) {
    requireCleared(SubjectType.DEPARTMENT, organizationId);
  }

  private void requireCleared(SubjectType type, String id) {
    if (!find(type, id).labels().isEmpty())
      throw new IllegalStateException("请先撤销该主体的内容标签授权");
  }
}
