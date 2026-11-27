package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import mailuo.workbench.ai.conversation.adapter.out.mongo.MongoAgentConversations;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.FinalizeTurn;
import mailuo.workbench.ai.conversation.application.GeneralTurns;
import mailuo.workbench.ai.conversation.application.PrepareTurn;
import mailuo.workbench.ai.conversation.port.out.AgentConversationStore;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.projects.application.Projects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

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

  @Bean FinalizeTurn finalizeTurn(PrepareTurn.ContractAmounts amounts, AgentConversations conversations) {
    return new FinalizeTurn(amounts, conversations);
  }

  @Bean GeneralTurns generalTurns(AgentConversations conversations, PrepareTurn prepare, FinalizeTurn finalize, Clock clock) {
    return new GeneralTurns(conversations, prepare, finalize, clock);
  }
}
