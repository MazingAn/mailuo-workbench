package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.util.UUID;
import mailuo.workbench.ai.conversation.adapter.out.mongo.MongoConversationOrganization;
import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;
import mailuo.workbench.ai.conversation.application.*;
import mailuo.workbench.ai.conversation.port.out.*;
import mailuo.workbench.business.contracts.port.out.ContractIntakeDraftStore;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.platform.identity.api.Actor;
import org.springframework.context.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class ConversationOrganizationConfiguration {
  @Bean MongoConversationOrganization conversationOrganizationStore(MongoDatabase db, JsonMapper json) {
    return new MongoConversationOrganization(db, json);
  }
  @Bean ConversationSubjects conversationSubjects(AgentConversations conversations, ContractIntakeDraftStore drafts,
      ContractManagement contracts, ProjectReferences projects) {
    return new ConversationSubjects() {
      public void requireAvailable(Actor actor, Kind kind, String id) {
        switch (kind) {
          case GENERAL -> conversations.get(actor.employeeId(), id);
          case CONTRACT_DRAFT -> {
            UUID uuid;
            try { uuid = UUID.fromString(id); } catch (RuntimeException invalid) { throw new AgentConversations.Missing(); }
            drafts.find(actor.employeeId(), uuid).orElseThrow(AgentConversations.Missing::new);
          }
          case CONTRACT_FOLLOW_UP -> {
            try { contracts.item(actor, id); }
            catch (ContractManagement.Missing missing) { throw new AgentConversations.Missing(); }
          }
        }
      }
      public void requireProject(Actor actor, String id) { projects.requireReadableScope(actor, id); }
      public Subject describeFollowUp(Actor actor, String id) {
        try {
          var item = contracts.item(actor, id);
          return new Subject(Kind.CONTRACT_FOLLOW_UP, id, item.title(), "合同对话 · " + item.number(), null);
        } catch (ContractManagement.Missing missing) { throw new AgentConversations.Missing(); }
      }
      public java.util.List<Subject> owned(Actor actor) {
        var result = new java.util.ArrayList<Subject>();
        conversations.list(actor.employeeId(), true).forEach(c ->
            result.add(new Subject(Kind.GENERAL, c.id(), c.title(), "普通对话", c.updatedAt())));
        for (int offset = 0;; offset += 30) {
          var page = drafts.recent(actor.employeeId(), true, offset);
          page.forEach(d -> result.add(new Subject(Kind.CONTRACT_DRAFT, d.id().toString(),
              d.title() == null || d.title().isBlank() ? d.filename() : d.title(),
              d.registered() ? "合同录入对话 · 已登记" : "合同录入对话", d.updatedAt())));
          if (page.size() < 30) break;
        }
        return result;
      }
    };
  }
  @Bean OrganizeConversations organizeConversations(ConversationOrganizationStore store, ConversationSubjects subjects, Clock clock) {
    return new OrganizeConversations(store, subjects, clock);
  }
}
