package mailuo.workbench.platform.identity.api;

/** 核验员工当前仍属于本工作站的企业。具体共享范围及受保护字段由资源所属领域裁决。 */
@FunctionalInterface
public interface SharedBusinessReader {
  boolean activeEmployee(Actor actor);
}
