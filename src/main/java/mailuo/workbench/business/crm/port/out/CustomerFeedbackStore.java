package mailuo.workbench.business.crm.port.out;

import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.crm.api.CustomerFeedback.Category;
import mailuo.workbench.business.crm.api.CustomerFeedback.Entry;

public interface CustomerFeedbackStore {
  List<Entry> list(String personId, Category category, int offset, int limit);

  Optional<Entry> find(String personId, String id);

  /** A previous version of zero creates a new entry. */
  boolean save(String personId, Entry entry, long previousVersion);
}
