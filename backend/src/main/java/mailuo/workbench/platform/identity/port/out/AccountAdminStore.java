package mailuo.workbench.platform.identity.port.out;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 管理用的安全投影不含密码散列、会话或引导配置。 */
public interface AccountAdminStore extends IdentityStore {
    record AccountSummary(String personId, String username, boolean enabled, boolean superAdmin) {}
    boolean accountExists(String personId, String canonicalUsername);
    List<AccountSummary> accountSummaries();
    Optional<AccountSummary> accountSummary(String personId);
    Set<String> protectedAdministratorIds();
    void renameOrdinaryAccount(String personId, String expectedLogin, String replacement);
    void replaceOrdinaryPassword(String personId, String passwordHash);
    void deleteOrdinaryAccount(String personId);
}
