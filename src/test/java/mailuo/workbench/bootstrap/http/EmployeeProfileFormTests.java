package mailuo.workbench.bootstrap.http;

import static org.junit.jupiter.api.Assertions.*;

import mailuo.workbench.bootstrap.http.DirectoryAdminController.PersonDetails;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class EmployeeProfileFormTests {
  private final JsonMapper mapper =
      JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

  private EmployeeProfile read(String fields) {
    return EmployeeProfileForm.from(
        mapper.readValue("{\"profile\":{" + fields + "}}", PersonDetails.class).profile());
  }

  @Test
  void absentProfileCanBeDistinguishedFromAnExplicitEmptyProfile() {
    assertNull(EmployeeProfileForm.from(mapper.readValue("{}", PersonDetails.class).profile()));
    assertEquals(EmployeeProfile.EMPTY, read(""));
  }

  @Test
  void reportsCannotBeSubmittedAsOrdinaryFormFields() {
    assertThrows(JacksonException.class, () -> read("\"reports\":[{\"reportRef\":\"fake\"}]"));
  }

  @Test
  void malformedDatesEnumerationsAndContactFieldsAreRejected() {
    assertThrows(IllegalArgumentException.class, () -> read("\"hireDate\":\"2025-02-29\""));
    assertThrows(IllegalArgumentException.class, () -> read("\"gender\":3"));
    assertThrows(IllegalArgumentException.class, () -> read("\"employmentStatus\":\"random\""));
    assertThrows(IllegalArgumentException.class, () -> read("\"workEmail\":\"missing-at\""));
    assertThrows(
        IllegalArgumentException.class, () -> read("\"tags\":[\"" + "a".repeat(65) + "\"]"));
  }
}
