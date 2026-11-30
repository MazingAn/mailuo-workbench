package mailuo.workbench.platform.identity.api;

/** 权限裁决的公开失败类型，调用方不依赖权限应用服务的实现。 */
public final class AccessDenied extends RuntimeException {
  public AccessDenied() { super("当前账号无权操作该资料或管理功能"); }
}
