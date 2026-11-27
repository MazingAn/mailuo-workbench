package mailuo.workbench.ai.conversation.port.out;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.platform.identity.api.Actor;
/** 查询只给标签；摘要与每次可见性由来源用例重新裁决。 */
public interface ResourceProvider {
  String kind();
  List<Label> search(Actor actor,String query,int limit);
  Summary resolve(Actor actor,String id);
  default Label describe(Actor actor,String id){return resolve(actor,id).label();}
  default void authorize(Actor actor,String id){resolve(actor,id);}
}
