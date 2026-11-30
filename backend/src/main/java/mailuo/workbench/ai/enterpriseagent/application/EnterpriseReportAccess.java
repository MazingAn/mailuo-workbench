package mailuo.workbench.ai.enterpriseagent.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;

/** 公司查询的两种调用主体。服务凭据仅供企业端的只读报表工具使用。 */
public final class EnterpriseReportAccess {
  public static final String READ_COMPANY = "reports.company.read";
  public static final String SERVICE_ID = "enterprise:operating-reports";

  public static final class InvalidCredential extends RuntimeException {}

  private final byte[] serviceKeyHash;
  private final ResourceAccess access;

  public EnterpriseReportAccess(String serviceKey, ResourceAccess access) {
    this.access = access;
    if (!serviceKey.isEmpty() && !serviceKey.matches("[!-~]{32,256}"))
      throw new IllegalArgumentException("企业统计服务凭据须为 32 至 256 位无空格的可见 ASCII 字符");
    this.serviceKeyHash = serviceKey.isEmpty() ? null : digest(serviceKey);
  }

  public String authenticateService(String authorization) {
    if (serviceKeyHash == null || authorization == null || authorization.length() > 263
        || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)
        || !MessageDigest.isEqual(serviceKeyHash, digest(authorization.substring(7))))
      throw new InvalidCredential();
    return SERVICE_ID;
  }

  public String delegate(Actor leader) {
    access.require(leader, READ_COMPANY, null, null);
    return SERVICE_ID + ":by:" + leader.employeeId();
  }

  private static byte[] digest(String value) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
