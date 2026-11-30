package mailuo.workbench.platform.identity.api;

/** 在一个已认证请求中，按动作与资料归属核验员工的有效授权。 */
public interface ResourceAccess {
  boolean permits(Actor actor, String action, String organizationId, String personId);

  void require(Actor actor, String action, String organizationId, String personId);
}
