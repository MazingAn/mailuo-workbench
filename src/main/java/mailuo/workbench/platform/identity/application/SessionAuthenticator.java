package mailuo.workbench.platform.identity.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import mailuo.workbench.platform.identity.port.out.IdentityDirectory;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.api.InvalidSessionException;
import mailuo.workbench.platform.identity.port.out.IdentityStore;
import mailuo.workbench.platform.identity.port.out.IdentityStore.Account;
import mailuo.workbench.platform.identity.port.out.IdentityStore.Session;

public final class SessionAuthenticator implements Identity {
  public record IssuedSession(String accessToken, String tokenType, Instant expiresAt) {
    @Override
    public String toString() {
      return "IssuedSession[expiresAt=" + expiresAt + "]";
    }
  }

  public record EmployeeProfile(String employeeId, String displayName, List<String> permissions,
                                List<String> globalPermissions) {}

  /** 供服务端使用，HTTP 只返回展示资料和权限键。 */
  public record VerifiedEmployee(Actor actor, String displayName) {
    public EmployeeProfile profile() {
      return new EmployeeProfile(actor.employeeId(), displayName, actor.permissions(), actor.globalPermissions());
    }
  }

  private static final Duration SESSION_LIFETIME = Duration.ofHours(8);
  private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
  private static final SecureRandom RANDOM = new SecureRandom();
  private final IdentityStore store;
  private final Clock clock;
  private final IdentityDirectory directory;
  private java.util.function.UnaryOperator<Actor> permissions =
      java.util.function.UnaryOperator.identity();

  public void usePermissions(java.util.function.UnaryOperator<Actor> resolver) {
    this.permissions = java.util.Objects.requireNonNull(resolver);
  }

  public SessionAuthenticator(IdentityStore store, Clock clock, IdentityDirectory directory) {
    this.store = store;
    this.clock = clock;
    this.directory = directory;
  }

  public void createAccount(String employeeId, String username, char[] password) {
    if (employeeId == null || employeeId.isBlank() || directory.findPerson(employeeId).isEmpty()) {
      throw new IllegalArgumentException("请先建立员工人员档案");
    }
    store.createAccount(newAccount(employeeId, username, password));
  }

  /** 提前验证凭据；供跨人员档案和账号两个集合的可信开户流程使用。 */
  public Account newAccount(String employeeId, String username, char[] password) {
    String loginName = requireLoginName(username);
    if (employeeId == null || employeeId.isBlank()) throw new IllegalArgumentException("缺少人员标识");
    return new Account(
        employeeId,
        loginName,
        WorkstationPasswords.hash(password),
        true,
        UUID.randomUUID().toString());
  }

  public void setEnabled(String employeeId, boolean enabled) {
    if (employeeId == null || employeeId.isBlank()) {
      throw new IllegalArgumentException("缺少人员标识");
    }
    store.setEnabled(employeeId, enabled);
  }

  public IssuedSession login(String username, char[] password) {
    Account account = authenticate(username, password);
    return issueSession(account);
  }

  private Account authenticate(String username, char[] password) {
    String loginName = normalizeUsername(username);
    Account account = loginName == null ? null : store.findByUsername(loginName).orElse(null);
    if (!WorkstationPasswords.matches(password, account == null ? null : account.passwordHash())
        || account == null
        || !account.enabled()
        || directory.findPerson(account.employeeId()).isEmpty()) {
      throw new InvalidSessionException();
    }
    return account;
  }

  private IssuedSession issueSession(Account account) {
    byte[] bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    String hash = hashToken(token);
    Instant expiresAt = clock.instant().plus(SESSION_LIFETIME).truncatedTo(ChronoUnit.MILLIS);
    store.saveSession(hash, new Session(account.employeeId(), account.version(), expiresAt));
    // 校验密码期间发生停用再启用，也不能为刚读到的旧版本签发有效凭据。
    if (!store.isCurrentAccount(account.employeeId(), account.version())) {
      store.removeSession(hash);
      throw new InvalidSessionException();
    }
    return new IssuedSession(token, "Bearer", expiresAt);
  }

  @Override
  public Actor currentActor(String bearerToken) {
    return verifiedEmployee(bearerToken).actor();
  }

  public EmployeeProfile currentProfile(String bearerToken) {
    return verifiedEmployee(bearerToken).profile();
  }

  public VerifiedEmployee verifiedEmployee(String bearerToken) {
    String hash = hashToken(bearerToken);
    Session session = store.findSession(hash).orElseThrow(InvalidSessionException::new);
    if (!session.expiresAt().isAfter(clock.instant())) {
      throw new InvalidSessionException();
    }
    var actor =
        store
            .findCurrentActor(session.employeeId(), session.accountVersion())
            .orElseThrow(InvalidSessionException::new);
    var person =
        directory.findPerson(session.employeeId()).orElseThrow(InvalidSessionException::new);
    return new VerifiedEmployee(permissions.apply(actor), person.displayName());
  }

  public void logout(String bearerToken) {
    currentActor(bearerToken);
    store.removeSession(hashToken(bearerToken));
  }

  public static String requireLoginName(String username) {
    String normalized = normalizeUsername(username);
    if (normalized == null) throw new IllegalArgumentException("请输入有效的工作站登录名（最长 128 个字符）");
    return normalized;
  }

  private static String normalizeUsername(String username) {
    if (username == null || username.length() > 128) {
      return null;
    }
    String normalized = username.strip().toLowerCase(Locale.ROOT);
    if (normalized.isEmpty()
        || normalized.length() > 128
        || normalized.chars().anyMatch(Character::isISOControl)) {
      return null;
    }
    return normalized;
  }

  private static String hashToken(String token) {
    if (token == null || !TOKEN.matcher(token).matches()) {
      throw new InvalidSessionException();
    }
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("JVM 无法计算会话摘要", e);
    }
  }
}
