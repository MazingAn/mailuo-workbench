package mailuo.workbench.platform.identity.application;

import java.util.Optional;
import mailuo.workbench.platform.identity.port.out.AccountAdminStore;
import mailuo.workbench.platform.identity.port.out.AccountAdminStore.AccountSummary;

/** 员工登录身份的维护规则；超级管理员的登录名归本机引导配置所有。 */
public final class AccountMaintenance {
    private final AccountAdminStore store;
    public AccountMaintenance(AccountAdminStore store) { this.store = store; }
    public Optional<AccountSummary> account(String id) { return store.accountSummary(id); }
    public void rename(String id, String username) {
        var next = SessionAuthenticator.requireLoginName(username);
        var current = existing(id);
        if (next.equals(current.username())) return;
        if (current.superAdmin()) throw new IllegalStateException("超级管理员的登录名由工作站配置管理，不能修改");
        store.renameOrdinaryAccount(id, current.username(), next);
    }
    public void setEnabled(String id, boolean enabled) {
        var current = existing(id);
        if (!enabled && current.superAdmin()) throw new IllegalStateException("不能停用超级管理员");
        store.setEnabled(id, enabled);
    }
    public void delete(String id) {
        if (existing(id).superAdmin()) throw new IllegalStateException("不能删除超级管理员");
        store.deleteOrdinaryAccount(id);
    }
    public void resetPassword(String id, char[] password) {
        if (existing(id).superAdmin()) throw new IllegalStateException("超级管理员凭据由工作站配置维护");
        store.replaceOrdinaryPassword(id, WorkstationPasswords.hash(password));
    }
    private AccountSummary existing(String id) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("缺少人员标识");
        return account(id).orElseThrow(() -> new IllegalArgumentException("找不到员工账号"));
    }
}
