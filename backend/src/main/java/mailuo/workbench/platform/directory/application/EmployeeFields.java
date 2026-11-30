package mailuo.workbench.platform.directory.application;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mailuo.workbench.platform.directory.domain.EmployeeField;
import mailuo.workbench.platform.directory.port.out.EmployeeFieldStore;
import mailuo.workbench.platform.directory.port.out.EmployeeFieldStore.Values;

public final class EmployeeFields {
  private final EmployeeFieldStore store;

  public EmployeeFields(EmployeeFieldStore store) {
    this.store = store;
  }

  public List<EmployeeField> definitions() {
    return store.definitions();
  }

  public Values values(String personId) {
    return store.values(DirectoryEditor.required(personId));
  }

  public void saveDefinition(EmployeeField field) {
    for (var other : definitions()) {
      if (field.key().equals(other.key())) {
        if (field.kind() != other.kind()) throw new IllegalArgumentException("已创建字段的类型固定，请新建另一字段");
        if (field.kind() == EmployeeField.Kind.CHOICE
            && !field.options().containsAll(store.usedValues(field.key())))
          throw new IllegalStateException("选项仍被员工资料使用，请保留该选项或先更正资料");
      } else if (field.enabled() && other.enabled() && field.label().equals(other.label())) {
        throw new IllegalArgumentException("已有同名的启用字段");
      }
    }
    store.saveDefinition(field);
  }

  public void updateValues(String personId, long version, Map<String, String> changes) {
    if (changes == null) throw new IllegalArgumentException("缺少字段变更");
    var before = values(personId);
    if (version != before.version()) throw new IllegalStateException("员工扩展资料已更新，请重新读取");
    var definitions = new HashMap<String, EmployeeField>();
    for (var field : definitions()) definitions.put(field.key(), field);
    var after = new HashMap<>(before.entries());
    for (var entry : changes.entrySet()) {
      var field = definitions.get(entry.getKey());
      if (field == null || !field.enabled()) throw new IllegalArgumentException("字段不存在或已停用");
      var value = field.normalize(entry.getValue());
      if (value == null) after.remove(field.key());
      else after.put(field.key(), value);
    }
    if (!before.entries().equals(after)) store.replaceValues(personId, version, after);
  }
}
