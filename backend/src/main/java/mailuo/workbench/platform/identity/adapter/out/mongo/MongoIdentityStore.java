package mailuo.workbench.platform.identity.adapter.out.mongo;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.ReturnDocument;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.port.out.AccountAdminStore;
import org.bson.Document;
import java.util.Date;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.or;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.combine;
import static com.mongodb.client.model.Updates.set;
import static com.mongodb.client.model.Updates.setOnInsert;

public final class MongoIdentityStore implements AccountAdminStore {

    private final MongoCollection<Document> accounts;
    private final MongoCollection<Document> sessions;
    private final MongoCollection<Document> bootstrapAdmins;
    private boolean indexesReady;

    public MongoIdentityStore(MongoDatabase database) {
        var authoritative = database.withReadPreference(ReadPreference.primary())
                .withWriteConcern(WriteConcern.MAJORITY);
        accounts = authoritative.getCollection("employee_accounts");
        sessions = authoritative.getCollection("employee_sessions");
        bootstrapAdmins = authoritative.getCollection("bootstrap_admins");
    }

    // 构造时只绑定集合。首次写入前才连数据库，且必须成功安装唯一约束。
    private synchronized void ensureIndexes() {
        if (!indexesReady) {
            accounts.createIndex(ascending("username"), new IndexOptions().unique(true));
            accounts.createIndex(ascending("superAdmin"), new IndexOptions().unique(true)
                    .partialFilterExpression(eq("superAdmin", true)));
            sessions.createIndex(ascending("expiresAt"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
            indexesReady = true;
        }
    }

    @Override
    public void createAccount(Account account) {
        insertAccount(account, false);
    }

    /** 仅用于可信本机引导；唯一部分索引保证所有进程合计最多一位超级管理员。 */
    public void createSuperAdmin(Account account) {
        insertAccount(account, true);
    }

    private void insertAccount(Account account, boolean superAdmin) {
        ensureIndexes();
        var document = new Document("_id", account.employeeId())
                .append("username", account.username()).append("passwordHash", account.passwordHash())
                .append("enabled", account.enabled()).append("version", account.version());
        if (superAdmin) document.append("superAdmin", true);
        try {
            accounts.insertOne(document);
        } catch (MongoWriteException failure) {
            if (failure.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) {
                // 同一配置并发启动，胜出的账号已经可用。
                if (superAdmin && configuredSuperAdminId(account.username()).filter(account.employeeId()::equals).isPresent()) return;
                throw new IllegalStateException(superAdmin ? "该员工、登录名或超级管理员已存在，请核对后重试" : "该员工或登录名已有账号", failure);
            }
            throw failure;
        }
    }

    /** 查询包含停用账号。只要登录名和超级管理员身份匹配，启动引导就保留该账号。 */
    public Optional<String> configuredSuperAdminId(String loginName) {
        var admin = accounts.find(or(eq("username", loginName), eq("superAdmin", true)))
                .projection(include("username", "superAdmin")).first();
        if (admin == null) return Optional.empty();
        if (!admin.getBoolean("superAdmin", false)) {
            throw new IllegalStateException("mailuo.admin.username 已被普通员工账号占用");
        }
        if (!loginName.equals(admin.getString("username"))) {
            throw new IllegalStateException("数据库已有其他登录名的超级管理员，请核对 mailuo.admin.username");
        }
        return Optional.of(admin.getString("_id"));
    }

    /** 人员绑定独立于可删除的账号；旧工作站沿用原人员标识，同一登录名并发建号共用一个标识。 */
    public String bindBootstrapAdmin(String loginName, Optional<String> existingAdmin) {
        if (existingAdmin.isPresent()) {
            var known = bootstrapAdmins.find(eq("_id", loginName)).first();
            if (known != null && existingAdmin.get().equals(known.getString("personId"))) return existingAdmin.get();
        }
        var update = existingAdmin.isPresent() ? set("personId", existingAdmin.get())
                : setOnInsert("personId", UUID.randomUUID().toString());
        var binding = bootstrapAdmins.findOneAndUpdate(eq("_id", loginName), update,
                new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER));
        return binding.getString("personId");
    }

    public boolean accountExists(String personId, String canonicalUsername) {
        return accounts.find(or(eq("_id", personId), eq("username", canonicalUsername)))
                .projection(include("_id")).first() != null;
    }

    public List<AccountSummary> accountSummaries() {
        return accounts.find().projection(include("username", "enabled", "superAdmin")).map(d ->
                new AccountSummary(d.getString("_id"), d.getString("username"), d.getBoolean("enabled", false),
                        d.getBoolean("superAdmin", false))).into(new ArrayList<>());
    }

    @Override public Optional<AccountSummary> accountSummary(String personId) {
        var d = accounts.find(eq("_id", personId)).projection(include("username", "enabled", "superAdmin")).first();
        return Optional.ofNullable(d).map(row -> new AccountSummary(row.getString("_id"), row.getString("username"),
                row.getBoolean("enabled", false), row.getBoolean("superAdmin", false)));
    }

    @Override
    public java.util.Set<String> protectedAdministratorIds() {
        var ids = new java.util.HashSet<String>();
        accounts.find(eq("superAdmin", true)).projection(include("_id"))
                .map(d -> d.getString("_id")).into(ids);
        bootstrapAdmins.find().projection(include("personId"))
                .map(d -> d.getString("personId")).into(ids);
        return ids;
    }

    @Override public void renameOrdinaryAccount(String id, String expectedLogin, String replacement) {
        ensureIndexes();
        try {
            var condition = and(eq("_id", id), eq("username", expectedLogin),
                    com.mongodb.client.model.Filters.ne("superAdmin", true));
            if (accounts.updateOne(condition, combine(set("username", replacement),
                    set("version", UUID.randomUUID().toString()))).getMatchedCount() == 0)
                throw new IllegalStateException("账号已改变，请刷新");
        } catch (MongoWriteException failure) {
            if (failure.getError().getCategory() == ErrorCategory.DUPLICATE_KEY)
                throw new IllegalStateException("该登录名已由其他员工使用", failure);
            throw failure;
        }
    }

    @Override public void replaceOrdinaryPassword(String id, String passwordHash) {
        var ordinary = and(eq("_id", id), com.mongodb.client.model.Filters.ne("superAdmin", true));
        var change = combine(set("passwordHash", passwordHash), set("version", UUID.randomUUID().toString()));
        if (accounts.updateOne(ordinary, change).getMatchedCount() == 0)
            throw new IllegalStateException("账号已改变或受保护，请刷新");
    }

    @Override public void deleteOrdinaryAccount(String id) {
        if (accounts.deleteOne(and(eq("_id", id), com.mongodb.client.model.Filters.ne("superAdmin", true)))
                .getDeletedCount() == 0) throw new IllegalStateException("账号已改变或受保护，请刷新");
        // 会话再次鉴权必须匹配当前账号随机版本；即使同 ID 重建，旧凭据也不能复活。
    }

    @Override
    public Optional<Account> findByUsername(String username) {
        return Optional.ofNullable(accounts.find(eq("username", username)).first())
                .map(doc -> new Account(doc.getString("_id"), doc.getString("username"),
                        doc.getString("passwordHash"), doc.getBoolean("enabled", false), doc.getString("version")));
    }

    @Override
    public boolean isCurrentAccount(String employeeId, String version) {
        return findCurrentActor(employeeId, version).isPresent();
    }

    @Override
    public Optional<Actor> findCurrentActor(String employeeId, String version) {
        if (version == null || version.isBlank()) {
            return Optional.empty();
        }
        var active = and(eq("_id", employeeId), eq("enabled", true), eq("version", version));
        return Optional.ofNullable(accounts.find(active).projection(include("superAdmin")).first())
                .map(doc -> new Actor(employeeId, doc.getBoolean("superAdmin", false)));
    }

    @Override
    public void setEnabled(String employeeId, boolean enabled) {
        var change = and(eq("_id", employeeId), eq("enabled", !enabled));
        // 切换状态和替换版本在同一文档内原子完成。相同状态的重试保留现有会话。
        var updated = accounts.updateOne(change, combine(set("enabled", enabled),
                set("version", UUID.randomUUID().toString())));
        if (updated.getMatchedCount() == 0 && accounts.find(eq("_id", employeeId)).projection(include("_id")).first() == null) {
            throw new IllegalArgumentException("找不到员工账号");
        }
    }

    @Override
    public void saveSession(String tokenHash, Session session) {
        ensureIndexes();
        sessions.insertOne(new Document("_id", tokenHash)
                .append("employeeId", session.employeeId()).append("accountVersion", session.accountVersion())
                .append("expiresAt", Date.from(session.expiresAt())));
    }

    @Override
    public Optional<Session> findSession(String tokenHash) {
        return Optional.ofNullable(sessions.find(eq("_id", tokenHash)).first())
                .map(doc -> new Session(doc.getString("employeeId"), doc.getString("accountVersion"),
                        doc.getDate("expiresAt").toInstant()));
    }

    @Override
    public void removeSession(String tokenHash) {
        sessions.deleteOne(eq("_id", tokenHash));
    }
}
