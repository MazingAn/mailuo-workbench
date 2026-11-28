package mailuo.workbench.ai.conversation.application;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.RecordField;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;

/** Verifies exactly the authorized projection that was used to compose an answer. One instance per read request. */
final class BusinessEvidence implements ResourceProvider {
  static final String KIND = "BUSINESS_EVIDENCE";
  private static final String PRIMARY = "p/";
  private static final String FIELD = "f/";
  static final int MAX_ID_LENGTH = 60 + 1 + 256 + 1 + 43 + PRIMARY.length();
  private static final Pattern HASH = Pattern.compile("[A-Za-z0-9_-]{43}");
  private record Key(Actor actor, Ref ref, String projection) {}
  private final Map<String, ResourceProvider> sources;
  private final Map<Key, Optional<Summary>> readings = new HashMap<>();

  BusinessEvidence(Map<String, ResourceProvider> sources) { this.sources = sources; }
  @Override public String kind() { return KIND; }
  @Override public List<Label> search(Actor actor, String query, int limit) { return List.of(); }

  static Ref reference(Summary summary) {
    return reference(summary,"");
  }

  static Ref primaryReference(Summary summary) {
    return reference(ResourceContexts.isolated(summary),PRIMARY);
  }

  static Ref fieldReference(Summary summary, RecordField field) {
    if (!field.kind().equals(summary.label().reference().kind())) throw new IllegalArgumentException("字段来源不匹配");
    return reference(summary, FIELD + field.key() + "/");
  }

  private static Ref reference(Summary summary, String projection) {
    var origin = summary.label().reference();
    if (!validOrigin(origin)) throw new IllegalArgumentException("业务依据来源无效");
    return new Ref(KIND, projection + origin.kind() + "/" + origin.id() + "#" + fingerprint(summary,projection));
  }

  private static boolean validOrigin(Ref origin) {
    return ResourceContexts.validId(origin) && !KIND.equals(origin.kind()) && origin.kind().indexOf('/') < 0;
  }

  static boolean proves(Ref stamp, Ref root) {
    if (!KIND.equals(stamp.kind()) || !validOrigin(root)) return false;
    String id=stamp.id();
    int hash=id.length()-44;
    if (hash<1 || id.charAt(hash)!='#' || !HASH.matcher(id.substring(hash+1)).matches()) return false;
    String scope=id.substring(0,hash);
    if (scope.startsWith(PRIMARY)) scope=scope.substring(PRIMARY.length());
    else if (scope.startsWith(FIELD)) {
      int split=scope.indexOf('/',FIELD.length());
      if (split<0 || RecordField.fromKey(scope.substring(FIELD.length(),split)).filter(f->f.kind().equals(root.kind())).isEmpty())
        return false;
      scope=scope.substring(split+1);
    }
    return scope.equals(root.kind()+"/"+root.id());
  }

  static Optional<Ref> primaryOrigin(Ref stamp) {
    if (!KIND.equals(stamp.kind()) || !stamp.id().startsWith(PRIMARY)) return Optional.empty();
    int slash = stamp.id().indexOf('/', PRIMARY.length());
    int hash = stamp.id().length() - 44;
    if (slash <= PRIMARY.length() || hash <= slash + 1) return Optional.empty();
    var ref = new Ref(stamp.id().substring(PRIMARY.length(),slash),stamp.id().substring(slash+1,hash));
    return proves(stamp,ref) ? Optional.of(ref) : Optional.empty();
  }

  private Ref origin(String id) {
    int slash = id.indexOf('/');
    int hash = id.length() - 44;
    if (slash <= 0 || hash <= slash + 1 || id.charAt(hash) != '#' || !HASH.matcher(id.substring(hash + 1)).matches())
      throw new AgentConversations.Missing();
    var ref = new Ref(id.substring(0, slash), id.substring(slash + 1, hash));
    if (!validOrigin(ref) || !sources.containsKey(ref.kind())) throw new AgentConversations.Missing();
    return ref;
  }

  private Optional<Summary> read(Actor actor, Ref ref, String projection, RecordField field) {
    if (!validOrigin(ref) || !sources.containsKey(ref.kind())) return Optional.empty();
    return readings.computeIfAbsent(new Key(actor, ref, projection), key -> {
      try {
        var source = sources.get(ref.kind());
        if (field != null) return source.field(actor,ref.id(),field)
            .filter(value -> ref.equals(value.label().reference()) && value.dependencies().isEmpty() && value.text().length() <= 6000);
        boolean primary = PRIMARY.equals(projection);
        var value = primary ? source.primary(actor,ref.id()) : source.resolve(actor,ref.id());
        if (!ref.equals(value.label().reference())) return Optional.empty();
        return Optional.of(primary ? ResourceContexts.isolated(value) : ResourceContexts.bounded(value));
      } catch (AccessDenied | AgentConversations.Missing unavailable) {
        return Optional.empty();
      }
    });
  }

  @Override public Summary resolve(Actor actor, String id) {
    String projection = id.startsWith(PRIMARY) ? PRIMARY : "";
    RecordField field = null;
    if (id.startsWith(FIELD)) {
      int end = id.indexOf('/', FIELD.length());
      if (end < 0) throw new AgentConversations.Missing();
      field = RecordField.fromKey(id.substring(FIELD.length(),end)).orElseThrow(AgentConversations.Missing::new);
      projection = id.substring(0,end+1);
    }
    var ref = origin(id.substring(projection.length()));
    if (field != null && !field.kind().equals(ref.kind())) throw new AgentConversations.Missing();
    var current = read(actor, ref, projection, field).orElseThrow(AgentConversations.Missing::new);
    if (projection.isEmpty()) {
      if (current.dependencies().size() > 50) throw new AgentConversations.Missing();
      var visible = current.dependencies().stream().distinct().filter(dep -> read(actor, dep, "", null).isPresent()).toList();
      current = new Summary(current.label(),current.text(),visible);
    }
    var checked = reference(current,projection);
    if (!id.equals(checked.id())) throw new AgentConversations.Missing();
    var label = current.label();
    // Each related summary is cited independently. Opening this evidence only exposes its attested projection.
    return new Summary(new Label(checked, label.title(), label.detail(), label.tags(), label.version()), current.text());
  }

  private static String fingerprint(Summary summary, String projection) {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      if (PRIMARY.equals(projection)) field(digest, "primary-v1");
      else if (!projection.isEmpty()) field(digest, projection);
      var label = summary.label();
      field(digest, label.reference().kind());
      field(digest, label.reference().id());
      field(digest, label.title());
      field(digest, label.detail());
      field(digest, Long.toString(label.version()));
      size(digest, label.tags().size());
      label.tags().forEach(tag -> field(digest, tag));
      field(digest, summary.text());
      size(digest, summary.dependencies().size());
      for (var ref : summary.dependencies()) {
        field(digest, ref.kind());
        field(digest, ref.id());
      }
      return Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest());
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  private static void field(MessageDigest digest, String value) {
    if (value == null) {
      size(digest, -1);
      return;
    }
    var bytes = value.getBytes(StandardCharsets.UTF_8);
    size(digest, bytes.length);
    digest.update(bytes);
  }

  private static void size(MessageDigest digest, int value) {
    digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(value).array());
  }
}
