package mailuo.workbench.business.crm.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

public record CustomerCard(
    String id,
    String name,
    String organizationId,
    String categoryId,
    String contactName,
    String phone,
    String email,
    String notes,
    boolean enabled,
    long version,
    Type type,
    String companyId,
    List<String> aliases,
    @JsonInclude(JsonInclude.Include.NON_NULL) Rating rating,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty(access = JsonProperty.Access.READ_ONLY) String customerNumber) {
  public enum Type { PERSON, COMPANY }

  public record Rating(Integer stars, String reason) {
    public Rating {
      if (stars == null) {
        // Editable records can explicitly clear a rating without changing other fields.
        if (reason != null && !reason.isBlank()) throw new IllegalArgumentException("请先选择星级");
        reason = null;
      } else {
        if (stars < 1 || stars > 5) throw new IllegalArgumentException("客户星级须为 1 至 5 星");
        if (reason == null || reason.isBlank() || reason.strip().length() > 500)
          throw new IllegalArgumentException("请填写分级理由，最多 500 字");
        reason = reason.strip();
      }
    }
  }

  public CustomerCard(String id, String name, String organizationId, String categoryId, String contactName,
      String phone, String email, String notes, boolean enabled, long version) {
    this(id, name, organizationId, categoryId, contactName, phone, email, notes, enabled, version, Type.COMPANY, null);
  }

  public CustomerCard(String id, String name, String organizationId, String categoryId, String contactName,
      String phone, String email, String notes, boolean enabled, long version, Type type, String companyId) {
    this(id, name, organizationId, categoryId, contactName, phone, email, notes, enabled, version, type, companyId, List.of());
  }

  public CustomerCard(String id, String name, String organizationId, String categoryId, String contactName,
      String phone, String email, String notes, boolean enabled, long version, Type type, String companyId, List<String> aliases) {
    this(id, name, organizationId, categoryId, contactName, phone, email, notes, enabled, version, type, companyId, aliases, null);
  }

  public CustomerCard(String id, String name, String organizationId, String categoryId, String contactName,
      String phone, String email, String notes, boolean enabled, long version, Type type, String companyId,
      List<String> aliases, Rating rating) {
    this(id, name, organizationId, categoryId, contactName, phone, email, notes, enabled, version,
        type, companyId, aliases, rating, null);
  }

  public CustomerCard {
    if (id == null
        || !id.matches("[a-zA-Z0-9_-]{1,128}")
        || name == null
        || name.isBlank()
        || name.length() > 200
        || organizationId == null
        || organizationId.isBlank()
        || version < 0) throw new IllegalArgumentException("请填写客户编码、名称和负责部门");
    name = name.strip();
    if ((contactName != null && contactName.length() > 200)
        || (phone != null && phone.length() > 64)
        || (email != null && !email.isBlank() && !email.matches("[^@\\s]+@[^@\\s]+"))
        || (notes != null && notes.length() > 2000))
      throw new IllegalArgumentException("请核对客户联系资料");
    categoryId = categoryId == null || categoryId.isBlank() ? null : categoryId;
    type = type == null ? Type.COMPANY : type;
    companyId = companyId == null || companyId.isBlank() ? null : companyId.strip();
    if (companyId != null && (type != Type.PERSON || companyId.equals(id)
        || !companyId.matches("[a-zA-Z0-9_-]{1,128}")))
      throw new IllegalArgumentException("请为自然人选择有效的归口企业");
    if (aliases != null) aliases = normalizeAliases(type, name, aliases);
    if (rating != null && type != Type.COMPANY) throw new IllegalArgumentException("星级适用于单位客户");
    if (version == 0 && rating != null && rating.stars() == null) rating = null;
  }

  public CustomerCard preserveOmittedDetails(CustomerCard previous) {
    return new CustomerCard(id, name, organizationId, categoryId, contactName, phone, email, notes, enabled, version,
        type, companyId, aliases == null ? previous.aliases() : aliases, rating == null ? previous.rating() : rating);
  }

  private static List<String> normalizeAliases(Type type, String name, List<String> aliases) {
    if (aliases.isEmpty()) return List.of();
    if (type != Type.COMPANY || aliases.size() > 30)
      throw new IllegalArgumentException("企业可登记最多 30 个别称");
    var distinct = new LinkedHashMap<String, String>();
    var nameKey = lookupKey(name);
    for (var alias : aliases) {
      if (alias == null || alias.isBlank() || alias.length() > 200 || alias.chars().anyMatch(Character::isISOControl))
        throw new IllegalArgumentException("企业别称须填写 1 至 200 字且不含控制字符");
      var key = lookupKey(alias);
      if (!key.isEmpty() && !key.equals(nameKey)) distinct.putIfAbsent(key, alias.strip());
    }
    return List.copyOf(distinct.values());
  }

  public static String lookupKey(String name) {
    return Normalizer.normalize(name, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
        .replaceAll("(?U)\\s+", "");
  }
}
