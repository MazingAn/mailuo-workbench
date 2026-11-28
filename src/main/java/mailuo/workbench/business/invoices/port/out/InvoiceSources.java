package mailuo.workbench.business.invoices.port.out;
import java.util.List;
import mailuo.workbench.business.invoices.api.InvoiceFile.*;
import mailuo.workbench.platform.identity.api.Actor;
public interface InvoiceSources {
  record Department(String id,String name){}
  List<Department> departments();
  Source resolve(Actor actor,String kind,String id);
  default Source forConversation(Actor actor,String kind,String id) { throw new Unavailable(); }
  final class Unavailable extends RuntimeException{}
}
