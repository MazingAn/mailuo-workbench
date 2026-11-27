package mailuo.workbench.platform.directory.domain;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;

/** 管理员维护的员工档案。归属和在职状态都不是授权或任职事实。 */
public record EmployeeProfile(
    String homeOrganizationId,
    Gender gender,
    EmploymentStatus employmentStatus,
    String workPhone,
    String workEmail,
    LocalDate hireDate,
    List<String> specialties,
    List<String> tags,
    String notes) {
  public enum Gender {
    UNSPECIFIED,
    FEMALE,
    MALE,
    OTHER
  }

  public enum EmploymentStatus {
    UNSPECIFIED,
    PROBATION,
    ACTIVE,
    ON_LEAVE,
    LEFT
  }

  public static final EmployeeProfile EMPTY =
      new EmployeeProfile(null, null, null, null, null, null, null, null, null);

  public EmployeeProfile {
    homeOrganizationId =
        homeOrganizationId == null || homeOrganizationId.isBlank()
            ? null
            : homeOrganizationId.strip();
    gender = gender == null ? Gender.UNSPECIFIED : gender;
    employmentStatus = employmentStatus == null ? EmploymentStatus.UNSPECIFIED : employmentStatus;
    workPhone = text(workPhone, 64, "工作电话");
    workEmail = text(workEmail, 254, "工作邮箱");
    if (workEmail != null && !workEmail.matches("(?U)[^@\\s]+@[^@\\s]+"))
      throw new IllegalArgumentException("请填写有效的工作邮箱");
    if (hireDate != null && (hireDate.getYear() < 1 || hireDate.getYear() > 9999))
      throw new IllegalArgumentException("入职日期须为有效的 YYYY-MM-DD 日期");
    specialties = labels(specialties, "专业特长");
    tags = labels(tags, "标签");
    notes = text(notes, 2000, "备注");
  }

  private static String text(String value, int maxLength, String field) {
    if (value == null || value.isBlank()) return null;
    var result = value.strip();
    if (result.length() > maxLength)
      throw new IllegalArgumentException(field + "不能超过 " + maxLength + " 个字符");
    return result;
  }

  private static List<String> labels(List<String> values, String field) {
    if (values == null) return List.of();
    if (values.size() > 32) throw new IllegalArgumentException(field + "最多 32 项");
    var unique = new LinkedHashSet<String>();
    for (var item : values) {
      var label = text(item, 64, field);
      if (label != null) unique.add(label);
    }
    return List.copyOf(unique);
  }
}
