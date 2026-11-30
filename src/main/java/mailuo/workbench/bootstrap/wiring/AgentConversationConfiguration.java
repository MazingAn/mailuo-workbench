package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import mailuo.workbench.ai.conversation.adapter.out.mongo.MongoAgentConversations;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities;
import mailuo.workbench.ai.conversation.application.FinalizeTurn;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion;
import mailuo.workbench.ai.conversation.application.GeneralTurns;
import mailuo.workbench.ai.conversation.application.ScopedTurns;
import mailuo.workbench.ai.conversation.application.TurnPlanner;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.ai.conversation.application.ResourceContexts;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.ai.conversation.application.PrepareTurn;
import mailuo.workbench.ai.conversation.port.out.AgentConversationStore;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.projects.application.Projects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;

@Configuration(proxyBeanMethods = false)
public class AgentConversationConfiguration {
  @Bean
  MongoAgentConversations agentConversationStore(MongoDatabase database) {
    var store = new MongoAgentConversations(database);
    store.initializeIndexes();
    return store;
  }

  @Bean
  AgentConversations agentConversations(AgentConversationStore store, Clock clock) {
    return new AgentConversations(store, clock);
  }

  @Bean ProjectContractAmounts projectContractAmounts(Projects projects, ContractManagement contracts) {
    return new ProjectContractAmounts(projects, contracts);
  }

  @Bean PrepareTurn prepareTurn(PrepareTurn.ContractAmounts amounts) {
    return new PrepareTurn(amounts);
  }

  @Bean FinalizeTurn finalizeTurn(PrepareTurn.ContractAmounts amounts, AgentConversations conversations, DirectoryQuestion.Answers directory, ResourceContexts resources) {
    return new FinalizeTurn(amounts, conversations, directory, resources);
  }

  @Bean BusinessCapabilities businessCapabilities(java.util.List<BusinessCapabilities.Module> modules) {
    return new BusinessCapabilities(modules);
  }

  @Bean TurnIntent.Interpreter intentInterpreter(ModelGateway models, BusinessCapabilities catalog) {
    return new WorkstationIntentInterpreter(models,catalog);
  }

  @Bean TurnPlanner turnPlanner(PrepareTurn local, TurnIntent.Interpreter interpreter, TurnIntent.Resources lookup, ResourceContexts resources, FinalizeTurn verifier,
      mailuo.workbench.ai.conversation.application.ContractRegisterQuestion.Answers register,
      mailuo.workbench.ai.conversation.application.ContractCustomer.Directory customers, mailuo.workbench.ai.conversation.application.BusinessCapabilities capabilities) {
    return new TurnPlanner(local, interpreter, lookup, resources, verifier, register, customers, capabilities);
  }

  @Bean GeneralTurns generalTurns(AgentConversations conversations, TurnPlanner planner, FinalizeTurn finalize, Clock clock) {
    return new GeneralTurns(conversations, planner, finalize, clock);
  }

  @Bean ScopedTurns scopedTurns(TurnPlanner planner, @Value("${mailuo.models.master-key}") String workstationKey) {
    byte[] root = Base64.getDecoder().decode(workstationKey);
    try {
      if (root.length != 32) throw new IllegalArgumentException("工作站主密钥须为 32 字节");
      var derivation = Mac.getInstance("HmacSHA256");
      derivation.init(new SecretKeySpec(root, "HmacSHA256"));
      var purpose = "mailuo-workbench/ai.conversation/scoped-employee-continuation/v1";
      return new ScopedTurns(planner, new SecretKeySpec(derivation.doFinal(purpose.getBytes(StandardCharsets.UTF_8)), "HmacSHA256"));
    } catch (GeneralSecurityException failure) {
      throw new IllegalStateException("无法派生合同员工候选的签名密钥", failure);
    } finally {
      Arrays.fill(root, (byte) 0);
    }
  }
}
