package mailuo.workbench.business.invoices.port.out;
import java.util.*;
import mailuo.workbench.business.invoices.api.InvoiceFile.*;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
public interface InvoiceStore {
  record Stored(Entry invoice,Map<String,OriginalBlob> originals){public Stored{originals=Map.copyOf(originals);}}
  record Scopes(Set<String> organizations,Set<String> selfOrganizations,String employeeId){public Scopes{organizations=Set.copyOf(organizations);selfOrganizations=Set.copyOf(selfOrganizations);}}
  record Filter(String query,String customerId,String contractId,String projectId,Status status){}
  Optional<Stored> find(String id);
  List<Stored> page(Scopes scopes,Filter filter,int offset,int limit);
  boolean save(Stored invoice,long expected);
}
