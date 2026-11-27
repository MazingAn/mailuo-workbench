package mailuo.workbench.platform.directory.api;

public record Classification(String id, String name, boolean enabled, long version, Kind kind) {
  public enum Kind { GENERAL, CUSTOMER_UNIT_NATURE }

  public Classification(String id, String name, boolean enabled, long version) {
    this(id, name, enabled, version, Kind.GENERAL);
  }

  public Classification {
    if (id == null
        || !id.matches("[a-zA-Z0-9_-]{1,128}")
        || name == null
        || name.isBlank()
        || name.length() > 100
        || version < 0) throw new IllegalArgumentException("分类编码和名称无效");
    name = name.strip();
    kind = kind == null ? Kind.GENERAL : kind;
  }
}
