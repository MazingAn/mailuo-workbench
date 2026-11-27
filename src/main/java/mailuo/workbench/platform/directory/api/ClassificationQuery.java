package mailuo.workbench.platform.directory.api;

import java.util.List;

/** 业务可查询分类，分类的保存与种子初始化仍归目录用例管理。 */
public interface ClassificationQuery {
  List<Classification> classifications();
  boolean isCategoryEnabled(String id);
  boolean isEnabledClassification(String id, Classification.Kind kind);
}
