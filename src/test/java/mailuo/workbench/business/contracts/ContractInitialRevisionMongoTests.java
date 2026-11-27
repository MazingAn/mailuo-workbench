package mailuo.workbench.business.contracts;
import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.UUID;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractRegister;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.api.ContractFile.Material;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Snapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
class ContractInitialRevisionMongoTests {
  @Test @EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
  void materialZeroFromIntakeAndLegacyMissingMaterialBothSupportFirstWriteButNotStaleOverwrite(){
    try(var client=MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))){var database=client.getDatabase("mailuo_qa_contract_zero_"+UUID.randomUUID().toString().replace("-",""));try{
      var store=new MongoContractRegister(database);var zero=new Material(0,"106.00","CNY","价款条款","技术内容","技术条款",null,null,null);
      store.register(new ContractRecord("legacy","QA-ZERO-1","旧登记","customer",1),"sales");
      store.registerIntake(new ContractRecord("intake","QA-ZERO-2","录入登记","customer",1),"sales",zero,Snapshot.unrecorded(null));
      for(var id:new String[]{"legacy","intake"}){
        var before=store.state(id).orElseThrow();assertEquals(0,before.draft().revision());
        var first=new Material(1,"106.00","CNY","价款条款","技术内容","技术条款","合同.pdf",null,null);
        store.save(before,"sales",first,null);assertEquals(1,store.state(id).orElseThrow().draft().revision());
        assertThrows(IllegalStateException.class,()->store.save(before,"sales",first,null));assertThrows(IllegalStateException.class,()->store.delete(before,"actor",Instant.now()));
      }
      store.registerIntake(new ContractRecord("delete-zero","QA-ZERO-3","零版删除","customer",1),"sales",zero,Snapshot.unrecorded(null));
      store.delete(store.state("delete-zero").orElseThrow(),"actor",Instant.now());assertTrue(store.state("delete-zero").isEmpty());
    }finally{database.drop();}}
  }
}
