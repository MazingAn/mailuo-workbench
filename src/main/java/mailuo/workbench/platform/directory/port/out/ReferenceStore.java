package mailuo.workbench.platform.directory.port.out;

import mailuo.workbench.platform.directory.api.Classification;
import java.util.List;
import mailuo.workbench.platform.directory.domain.*;

public interface ReferenceStore extends mailuo.workbench.platform.directory.api.ClassificationQuery {
  List<Classification> classifications();

  boolean isCategoryEnabled(String id);

  boolean isEnabledClassification(String id, Classification.Kind kind);

  void saveClassification(Classification classification);

  void seedClassifications(List<Classification> defaults);
}
