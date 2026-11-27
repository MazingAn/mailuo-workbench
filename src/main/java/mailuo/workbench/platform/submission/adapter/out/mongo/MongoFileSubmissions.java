package mailuo.workbench.platform.submission.adapter.out.mongo;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Indexes.ascending;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.submission.api.CommandMeta;
import mailuo.workbench.platform.submission.api.Receipt;
import mailuo.workbench.platform.submission.port.out.FileSubmissionStore;
import org.bson.Document;
import org.bson.conversions.Bson;

/** 修订、原件引用、提交事实、内容标签及回执共用一份不可变文档。 */
public final class MongoFileSubmissions implements FileSubmissionStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> revisions;

  public MongoFileSubmissions(MongoDatabase database) {
    revisions = database.getCollection("manual_file_revisions")
        .withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
  }

  public void initializeIndexes() {
    // 每次独立提交创建只有第 1 版的新文件。fileId 唯一保护版本与不覆盖约定。
    revisions.createIndex(ascending("fileId"), new IndexOptions().unique(true));
    revisions.createIndex(ascending("owner", "sopId", "sopVersion", "requestKey"),
        new IndexOptions().unique(true));
  }

  @Override
  public Optional<Revision> byRequest(Scope scope) {
    return find(and(eq("owner", scope.owner()), eq("sopId", scope.sopId()),
        eq("sopVersion", scope.sopVersion()), eq("requestKey", scope.requestKey())));
  }

  @Override
  public Optional<Revision> byReceipt(String owner, String receiptId) {
    return find(and(eq("owner", owner), eq("_id", receiptId)));
  }

  @Override
  public Optional<Revision> byFile(String owner, String fileId) {
    return find(and(eq("owner", owner), eq("fileId", fileId)));
  }

  @Override
  public Revision insertOrGet(Revision candidate) {
    try {
      revisions.insertOne(document(candidate));
      return candidate;
    } catch (MongoWriteException failure) {
      if (failure.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw failure;
      return byRequest(candidate.scope()).orElseThrow(() -> failure);
    }
  }

  @Override
  public void checkPersonDeletion(String personId) {
    if (revisions.find(eq("owner", personId)).projection(new Document("_id", 1)).first() != null)
      throw new IllegalStateException("该员工已关联正式文件提交");
  }

  @Override
  public void checkOrganizationDeletion(String organizationId) {
    // 本人文件没有部门引用。
  }

  private Optional<Revision> find(Bson filter) {
    return Optional.ofNullable(revisions.find(filter).first()).map(MongoFileSubmissions::revision);
  }

  private static Document document(Revision revision) {
    var scope = revision.scope();
    var receipt = revision.receipt();
    return new Document("_id", receipt.receiptId())
        .append("owner", scope.owner()).append("sopId", scope.sopId()).append("sopVersion", scope.sopVersion())
        .append("requestKey", scope.requestKey()).append("fileId", revision.fileId())
        .append("labels", revision.labels().stream().map(Enum::name).sorted().toList())
        .append("fileName", revision.fileName()).append("sha256", revision.original().sha256())
        .append("size", revision.original().size()).append("fileVersion", receipt.version())
        .append("ruleVersion", receipt.command().ruleVersion())
        .append("committedAt", Date.from(receipt.committedAt()));
  }

  private static Revision revision(Document doc) {
    var scope = new Scope(doc.getString("owner"), doc.getString("sopId"),
        doc.getLong("sopVersion"), doc.getString("requestKey"));
    var original = new OriginalBlob(doc.getString("sha256"), doc.getLong("size"));
    var command = new CommandMeta(scope.commandKey(), 0, doc.getString("ruleVersion"), original.sha256());
    var receipt = new Receipt(doc.getString("_id"), command, doc.getLong("fileVersion"),
        doc.getDate("committedAt").toInstant());
    var labels = doc.getList("labels", String.class, List.of()).stream()
        .map(ContentLabel::valueOf).collect(Collectors.toUnmodifiableSet());
    return new Revision(scope, receipt, doc.getString("fileId"), doc.getString("fileName"), original, labels);
  }
}
