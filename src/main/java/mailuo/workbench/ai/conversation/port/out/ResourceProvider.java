package mailuo.workbench.ai.conversation.port.out;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.ai.conversation.api.RecordField;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.platform.identity.api.Actor;
/** 查询只给标签；摘要与每次可见性由来源用例重新裁决。 */
public interface ResourceProvider {
  String kind();
  List<Label> search(Actor actor,String query,int limit);
  /** Local entity grounding; opt in only with a read-only, database-filtered exact lookup. */
  default List<Label> exact(Actor actor, List<String> terms, int limit) { return List.of(); }
  Summary resolve(Actor actor,String id);
  /** Sources with related-record lookups override this to read just the named record. */
  default Summary primary(Actor actor, String id) { return resolve(actor, id); }
  default Optional<Summary> field(Actor actor, String id, RecordField field) { return Optional.empty(); }
  record SigningCustomer(Ref customer, Summary relation) {}
  default Optional<SigningCustomer> signingCustomer(Actor actor, String contractId) { return Optional.empty(); }
  default Optional<String> selectedContract(Actor actor, String id, Ref receipt) { return Optional.empty(); }
  default Label describe(Actor actor,String id){return resolve(actor,id).label();}
  default void authorize(Actor actor,String id){resolve(actor,id);}
}
