package mailuo.workbench.bootstrap.http;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.directory.domain.EmployeeProfile.EmploymentStatus;
import mailuo.workbench.platform.directory.domain.EmployeeProfile.Gender;

/** 表单只能写人工档案字段。禁止把来源报告等未开放内容伪装成普通档案字段提交。 */
public record EmployeeProfileForm(
    String homeOrganizationId,
    String gender,
    String employmentStatus,
    String workPhone,
    String workEmail,
    String hireDate,
    List<String> specialties,
    List<String> tags,
    String notes) {
  @JsonAnySetter
  public void rejectUnknown(String name, Object ignored) {
    throw new IllegalArgumentException("档案不支持此字段：" + name);
  }

  static EmployeeProfile from(EmployeeProfileForm form) {
    if (form == null) return null;
    LocalDate date = null;
    if (form.hireDate != null && !form.hireDate.isBlank()) {
      try {
        date = LocalDate.parse(form.hireDate.strip());
      } catch (DateTimeParseException e) {
        throw new IllegalArgumentException("入职日期须为有效的 YYYY-MM-DD 日期");
      }
    }
    return new EmployeeProfile(
        form.homeOrganizationId,
        choice(Gender.class, form.gender, "性别"),
        choice(EmploymentStatus.class, form.employmentStatus, "在职状态"),
        form.workPhone,
        form.workEmail,
        date,
        form.specialties,
        form.tags,
        form.notes);
  }

  private static <T extends Enum<T>> T choice(Class<T> type, String value, String label) {
    if (value == null || value.isBlank()) return null;
    try {
      return Enum.valueOf(type, value.strip());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("不支持的" + label);
    }
  }
}
