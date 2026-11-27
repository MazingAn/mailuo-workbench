package mailuo.workbench.business.invoices;
import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.*;
import mailuo.workbench.business.invoices.adapter.out.mongo.MongoInvoices;
import mailuo.workbench.business.invoices.api.InvoiceFile.*;
import mailuo.workbench.business.invoices.port.out.InvoiceStore.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

class InvoiceMongoTests {
  Stored record(String id,String number,String org,String owner){var time=Instant.parse("2026-11-26T12:00:00Z");return new Stored(new Entry(id,1,org,owner,new Data(Direction.SALES,false,number,null,"2026-11-25","销售单位","购买单位","100","6","106","CNY",null,new Links("customer","contract","project")),Status.DRAFT,List.of(),owner,time,owner,time,null,null,null),Map.of());}
  @Test @EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
  void realMongoEnforcesNumberUniquenessVersionAndSelfDepartmentScopes(){
    try(var client=MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))){var database=client.getDatabase("mailuo_qa_invoice_"+UUID.randomUUID().toString().replace("-",""));try{
      var store=new MongoInvoices(database,JsonMapper.builder().build());var first=record("a","1001","sales","a");assertTrue(store.save(first,0));assertEquals(first,store.find("a").orElseThrow());
      assertFalse(store.save(record("duplicate","1001","other","b"),0));assertFalse(store.save(first,0));assertFalse(store.save(first,5));
      assertTrue(store.save(record("b","1002","sales","b"),0));assertTrue(store.save(record("c","1003","other","a"),0));
      var all=new Scopes(Set.of("sales"),Set.of(),"a");var self=new Scopes(Set.of(),Set.of("sales"),"a");var filter=new Filter("",null,null,null,null);
      assertEquals(2,store.page(all,filter,0,20).size());assertEquals(List.of("a"),store.page(self,filter,0,20).stream().map(r->r.invoice().id()).toList());
      assertTrue(store.page(new Scopes(Set.of(),Set.of(),"a"),filter,0,20).isEmpty());assertEquals(2,store.page(all,new Filter("","customer","contract","project",Status.DRAFT),0,20).size());
      assertTrue(store.page(all,new Filter(".*",null,null,null,null),0,20).isEmpty());assertThrows(IllegalStateException.class,()->store.checkPersonDeletion("a"));assertThrows(IllegalStateException.class,()->store.checkOrganizationDeletion("sales"));
    }finally{database.drop();}}
  }
}
