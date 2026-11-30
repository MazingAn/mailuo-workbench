package mailuo.workbench.platform.directory.domain;

import java.time.Instant;
import java.util.UUID;

/** 测评结果引用。量表与专业解释由实际测评提供者负责，档案字段不覆盖该记录。 */
public record EmployeeAssessment(
    UUID id,
    String personId,
    String instrument,
    String instrumentVersion,
    Instant assessedAt,
    String result,
    String reportRef,
    String consentRef,
    String recordedBy,
    Instant recordedAt) {
  public EmployeeAssessment {
    if (id == null
        || personId == null
        || personId.isBlank()
        || instrument == null
        || instrument.isBlank()
        || instrumentVersion == null
        || instrumentVersion.isBlank()
        || assessedAt == null
        || result == null
        || result.isBlank()
        || result.length() > 4000
        || instrument.length() > 200
        || instrumentVersion.length() > 128
        || consentRef == null
        || consentRef.isBlank()
        || consentRef.length() > 500
        || (reportRef != null && reportRef.length() > 500)
        || recordedBy == null
        || recordedAt == null) throw new IllegalArgumentException("请填写测评来源、版本、时间、结果及员工同意依据");
  }
}
