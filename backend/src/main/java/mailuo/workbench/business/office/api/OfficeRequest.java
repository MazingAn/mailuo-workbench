package mailuo.workbench.business.office.api;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.UUID;

/** 员工本人的申请。申请人和送审部门只取当前员工会话及其人事归属。 */
public final class OfficeRequest {
  private OfficeRequest() {}
  public enum Kind { REIMBURSEMENT, LEAVE, COMP_TIME }
  public static final int MAX_RECEIPT_BYTES = 4 * 1024 * 1024;
  public static final String PROCESS = "employee.office-request";

  public record Receipt(String filename, byte[] content) {
    public Receipt {
      filename = text(filename, 160, "凭据文件名");
      if (filename.contains("/") || filename.contains("\\") || filename.chars().anyMatch(Character::isISOControl))
        throw new IllegalArgumentException("凭据文件名无效");
      if (content == null || content.length < 4 || content.length > MAX_RECEIPT_BYTES)
        throw new IllegalArgumentException("凭据须为 4 MB 以内的非空 PDF、PNG 或 JPEG 文件");
      String name = filename.toLowerCase(Locale.ROOT);
      boolean valid = name.endsWith(".pdf") && starts(content, 0x25, 0x50, 0x44, 0x46, 0x2d)
          || name.endsWith(".png") && starts(content, 137, 80, 78, 71, 13, 10, 26, 10)
          || (name.endsWith(".jpg") || name.endsWith(".jpeg")) && starts(content, 255, 216, 255);
      if (!valid) throw new IllegalArgumentException("凭据扩展名与文件格式须为 PDF、PNG 或 JPEG");
      content = content.clone();
    }
    @Override public byte[] content() { return content.clone(); }
    private static boolean starts(byte[] data, int... signature) {
      if (data.length < signature.length) return false;
      for (int i = 0; i < signature.length; i++) if ((data[i] & 255) != signature[i]) return false;
      return true;
    }
  }

  public record Details(Kind kind, String reason, String amount, String voucher, LocalDateTime startAt,
      LocalDateTime endAt, String leaveType, String overtimeBasis) {
    public Details {
      if (kind == null) throw new IllegalArgumentException("请选择申请类型");
      reason = text(reason, 2000, "申请事由");
      voucher = optional(voucher, 300, "凭据编号或说明");
      if (kind == Kind.REIMBURSEMENT) {
        if (amount == null || !amount.matches("[0-9]{1,12}(\\.[0-9]{1,2})?") || new BigDecimal(amount).signum() <= 0)
          throw new IllegalArgumentException("报销金额须为正数，最多两位小数");
        amount = new BigDecimal(amount).setScale(2).toPlainString();
        if (startAt != null || endAt != null || leaveType != null || overtimeBasis != null)
          throw new IllegalArgumentException("报销申请字段不一致");
      } else {
        if (amount != null || voucher != null) throw new IllegalArgumentException("请假与调休不接受报销凭据或金额");
        if (startAt == null || endAt == null || !endAt.isAfter(startAt)
            || startAt.getSecond() != 0 || endAt.getSecond() != 0 || startAt.getNano() != 0 || endAt.getNano() != 0)
          throw new IllegalArgumentException("请填写精确到分钟的起止时间，结束须晚于开始");
        if (kind == Kind.LEAVE) {
          leaveType = text(leaveType, 40, "假别");
          if (overtimeBasis != null) throw new IllegalArgumentException("请假申请字段不一致");
        } else {
          overtimeBasis = text(overtimeBasis, 300, "调休依据");
          if (leaveType != null) throw new IllegalArgumentException("调休申请字段不一致");
        }
      }
    }
    public String title() {
      return switch (kind) {
        case REIMBURSEMENT -> "报销申请 · ¥" + amount;
        case LEAVE -> "请假申请 · " + leaveType;
        case COMP_TIME -> "调休申请";
      };
    }
    public String description(String filename) {
      if (kind == Kind.REIMBURSEMENT) return "报销金额（人民币）：" + amount
          + (voucher == null ? "" : "\n凭据编号或说明：" + voucher) + (filename == null ? "" : "\n凭据原件：" + filename);
      return "开始时间：" + startAt.toString().replace('T', ' ') + "\n结束时间：" + endAt.toString().replace('T', ' ')
          + (kind == Kind.LEAVE ? "\n假别：" + leaveType : "\n调休依据：" + overtimeBasis);
    }
  }

  public record Input(UUID requestKey, Details details, Receipt receipt) {
    public Input {
      if (requestKey == null || details == null) throw new IllegalArgumentException("申请标识和申请内容不能为空");
      if (details.kind() == Kind.REIMBURSEMENT && details.voucher() == null && receipt == null)
        throw new IllegalArgumentException("请提供凭据编号、说明或上传凭据原件");
      if (details.kind() != Kind.REIMBURSEMENT && receipt != null)
        throw new IllegalArgumentException("此申请类型不接受报销凭据");
    }
  }

  private static String optional(String value, int max, String label) {
    return value == null || value.isBlank() ? null : text(value, max, label);
  }
  private static String text(String value, int max, String label) {
    if (value == null || value.isBlank() || value.strip().length() > max)
      throw new IllegalArgumentException(label + "须有内容且最多 " + max + " 字");
    return value.strip();
  }
}
