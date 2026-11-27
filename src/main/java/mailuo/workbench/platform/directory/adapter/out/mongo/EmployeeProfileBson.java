package mailuo.workbench.platform.directory.adapter.out.mongo;

import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.set;

import java.time.LocalDate;
import java.util.List;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.directory.domain.EmployeeProfile.EmploymentStatus;
import mailuo.workbench.platform.directory.domain.EmployeeProfile.Gender;
import org.bson.Document;
import org.bson.conversions.Bson;

/** 人工维护字段的白名单：查询和修改都不触及该人员的其他资料。 */
final class EmployeeProfileBson {
  private EmployeeProfileBson() {}

  static Document encode(EmployeeProfile p) {
    return new Document("homeOrganizationId", p.homeOrganizationId())
        .append("gender", p.gender().name())
        .append("employmentStatus", p.employmentStatus().name())
        .append("workPhone", p.workPhone())
        .append("workEmail", p.workEmail())
        .append("hireDate", p.hireDate() == null ? null : p.hireDate().toString())
        .append("specialties", p.specialties())
        .append("tags", p.tags())
        .append("notes", p.notes());
  }

  static final Bson PROJECTION =
      include(encode(EmployeeProfile.EMPTY).keySet().stream().map(k -> "profile." + k).toList());

  static List<Bson> changes(EmployeeProfile p) {
    return encode(p).entrySet().stream()
        .map(e -> set("profile." + e.getKey(), e.getValue()))
        .toList();
  }

  static EmployeeProfile decode(Document person) {
    var d = person.get("profile", Document.class);
    if (d == null) return EmployeeProfile.EMPTY;
    var gender = d.getString("gender");
    var status = d.getString("employmentStatus");
    var date = d.getString("hireDate");
    return new EmployeeProfile(
        d.getString("homeOrganizationId"),
        gender == null ? null : Gender.valueOf(gender),
        status == null ? null : EmploymentStatus.valueOf(status),
        d.getString("workPhone"),
        d.getString("workEmail"),
        date == null ? null : LocalDate.parse(date),
        d.getList("specialties", String.class),
        d.getList("tags", String.class),
        d.getString("notes"));
  }
}
