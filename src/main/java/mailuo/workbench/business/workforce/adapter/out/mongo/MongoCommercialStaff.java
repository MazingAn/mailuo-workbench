package mailuo.workbench.business.workforce.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import mailuo.workbench.business.workforce.api.CommercialStaff.*;
import mailuo.workbench.business.workforce.port.out.CommercialStaffStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;

public final class MongoCommercialStaff implements CommercialStaffStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> bindings;
  private final MongoCollection<Document> profiles;

  public MongoCommercialStaff(MongoDatabase db) {
    var primary = db.withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    bindings = primary.getCollection("crm_position_capabilities");
    profiles = primary.getCollection("marketing_staff_profiles");
  }

  public Map<String, Binding> bindings(Collection<String> positions) {
    if (positions.isEmpty()) return Map.of();
    var result = new HashMap<String, Binding>();
    for (var doc : bindings.find(in("_id", positions))) {
      var id = doc.getString("_id");
      var capabilities = doc.getList("capabilities", String.class).stream()
          .map(Capability::valueOf).collect(Collectors.toUnmodifiableSet());
      result.put(id, new Binding(id, doc.getString("organizationId"), capabilities, doc.getLong("version")));
    }
    return result;
  }

  public void save(Binding binding) {
    var doc = new Document("organizationId", binding.organizationId())
        .append("capabilities", binding.capabilities().stream().map(Enum::name).sorted().toList());
    replace(bindings, binding.positionId(), binding.version(), doc);
  }

  public MarketingProfile profile(String id) {
    var doc = profiles.find(eq("_id", id)).first();
    if (doc == null) return new MarketingProfile(id, 0, "", "", "");
    return new MarketingProfile(id, doc.getLong("version"), doc.getString("region"), doc.getString("industry"),
        doc.getString("channel"));
  }

  public void save(MarketingProfile profile) {
    replace(profiles, profile.personId(), profile.version(), new Document("region", profile.region())
        .append("industry", profile.industry()).append("channel", profile.channel()));
  }

  private static void replace(MongoCollection<Document> collection, String id, long version, Document doc) {
    if (version < 0 || version == Long.MAX_VALUE) throw new IllegalArgumentException("资料版本无效");
    doc.append("_id", id).append("version", version + 1);
    if (version == 0) {
      try {
        collection.insertOne(doc);
        return;
      } catch (MongoWriteException failure) {
        if (failure.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw failure;
      }
    } else if (collection.replaceOne(and(eq("_id", id), eq("version", version)), doc).getMatchedCount() == 1) {
      return;
    }
    throw new IllegalStateException("资料已被修改，请重新读取后保存");
  }

  @Override public void checkPositionRelease(String id) {
    if (bindings.find(and(eq("_id", id), exists("capabilities.0"))).first() != null)
      throw new IllegalStateException("请先撤销该岗位的业务职责，再移动或删除岗位");
  }
  @Override public void checkPersonDeletion(String id) {
    var profile = profile(id);
    if (!profile.region().isEmpty() || !profile.industry().isEmpty() || !profile.channel().isEmpty())
      throw new IllegalStateException("该员工仍有市场职责资料");
  }
  @Override public void checkOrganizationDeletion(String id) {
    // 岗位本身由目录维护组织引用。此处没有独立的组织实体。
  }
}
