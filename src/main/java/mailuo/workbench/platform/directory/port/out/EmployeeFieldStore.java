package mailuo.workbench.platform.directory.port.out;

import java.util.List;
import java.util.Map;
import mailuo.workbench.platform.directory.domain.EmployeeField;

public interface EmployeeFieldStore {
  record Values(long version, Map<String, String> entries) {
    public Values {
      entries = Map.copyOf(entries);
    }
  }

  List<EmployeeField> definitions();

  List<String> usedValues(String key);

  void saveDefinition(EmployeeField field);

  Values values(String personId);

  void replaceValues(String personId, long expectedVersion, Map<String, String> values);
}
