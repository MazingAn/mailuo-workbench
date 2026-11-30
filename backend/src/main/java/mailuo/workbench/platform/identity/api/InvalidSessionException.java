package mailuo.workbench.platform.identity.api;

/** 登录失败、凭据缺失、过期或撤销对调用方返回同一错误。 */
public final class InvalidSessionException extends RuntimeException {
    public InvalidSessionException() {
        super("员工凭据无效或会话已失效");
    }
}
