package mailuo.workbench.platform.identity.api;

import java.util.Set;

/** 按当前任职和个人授权核验资源所需的全部内容标签。 */
@FunctionalInterface
public interface ContentLabelPolicy {
  boolean covers(Actor actor, Set<ContentLabel> labels);
}
