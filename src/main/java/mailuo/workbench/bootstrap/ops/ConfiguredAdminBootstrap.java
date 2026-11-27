package mailuo.workbench.bootstrap.ops;

import java.util.Arrays;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.identity.adapter.out.mongo.MongoIdentityStore;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** 仅在工作站 HTTP 服务启动时，根据本机配置初始化缺失的超级管理员账号。 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
final class ConfiguredAdminBootstrap implements InitializingBean {
    private final Environment environment;
    private final MongoIdentityStore store;
    private final MongoDirectory directory;
    private final SessionAuthenticator identity;
    private final WorkstationDirectoryWriter writer;

    ConfiguredAdminBootstrap(Environment environment, MongoIdentityStore store, MongoDirectory directory,
                             SessionAuthenticator identity, WorkstationDirectoryWriter writer) {
        this.environment = environment;
        this.store = store;
        this.directory = directory;
        this.identity = identity;
        this.writer = writer;
    }

    @Override
    public void afterPropertiesSet() {
        String username = environment.getProperty("mailuo.admin.username", "");
        String password = environment.getProperty("mailuo.admin.password", "");
        if (username.isEmpty() && password.isEmpty()) return;
        if (username.isBlank() || password.isEmpty()) {
            throw new IllegalArgumentException("须同时设置 mailuo.admin.username 和 mailuo.admin.password");
        }

        writer.run(() -> initialize(username, password));
    }

    private void initialize(String username, String password) {
        String loginName = SessionAuthenticator.requireLoginName(username);
        var existing = store.configuredSuperAdminId(loginName);
        String personId = store.bindBootstrapAdmin(loginName, existing);
        if (existing.isPresent()) return;

        char[] secret = password.toCharArray();
        try {
            var candidate = identity.newAccount(personId, loginName, secret);
            if (directory.findPerson(personId).isEmpty()) directory.ensurePerson(personId, "超级管理员");
            store.createSuperAdmin(candidate);
        } finally {
            Arrays.fill(secret, '\0');
        }
    }
}
