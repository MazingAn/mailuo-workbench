package mailuo.workbench.ai.lexicon.port.out;

import java.util.List;
import mailuo.workbench.ai.lexicon.api.Vocabulary.Term;
import mailuo.workbench.platform.identity.api.Actor;

public interface VocabularySources {
  /** 必须在所属业务的权限裁决后返回；不得返回全库再交给客户端过滤。 */
  List<Term> authorizedTerms(Actor actor);
}
