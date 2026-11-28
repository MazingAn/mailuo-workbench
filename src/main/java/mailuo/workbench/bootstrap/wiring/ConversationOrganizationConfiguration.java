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
      public Kind availableKind(Actor actor, Kind kind, String id) {
        if (kind == Kind.GENERAL) {
          conversations.get(actor.employeeId(), id);
          return kind;
        }
        if (kind == Kind.CONTRACT_DRAFT) {
          UUID uuid;
          try { uuid = UUID.fromString(id); } catch (RuntimeException invalid) { throw new AgentConversations.Missing(); }
          var draft = drafts.find(actor.employeeId(), uuid);
          if (draft.isPresent() && draft.get().registered() == null) return kind;
        }
        describeFollowUp(actor, id);
        return Kind.CONTRACT_FOLLOW_UP;
      }
      public void requireProject(Actor actor, String id) { projects.requireReadableScope(actor, id); }
      public Subject describeFollowUp(Actor actor, String id) {
        try {
          var record = contracts.followUp(actor, id).contract().record();
          return new Subject(Kind.CONTRACT_FOLLOW_UP, id, record.title(), "合同对话 · " + record.number(), null);
        } catch (ContractManagement.Missing missing) { throw new AgentConversations.Missing(); }
      }
      public java.util.List<Subject> owned(Actor actor) {
        var result = new java.util.ArrayList<Subject>();
        conversations.list(actor.employeeId(), true).forEach(c ->
            result.add(new Subject(Kind.GENERAL, c.id(), c.title(), "普通对话", c.updatedAt())));
        for (int offset = 0;; offset += 30) {
          var page = drafts.recent(actor.employeeId(), false, offset);
          page.forEach(d -> result.add(new Subject(Kind.CONTRACT_DRAFT, d.id().toString(),
              d.title() == null || d.title().isBlank() ? d.filename() : d.title(),
              "合同录入对话", d.updatedAt())));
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
