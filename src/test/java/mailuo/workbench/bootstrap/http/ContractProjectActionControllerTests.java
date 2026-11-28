package mailuo.workbench.bootstrap.http;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.ResourceContexts;
import mailuo.workbench.ai.conversation.domain.ActionDraft;
import mailuo.workbench.ai.conversation.domain.AgentConversation;
import mailuo.workbench.ai.conversation.port.out.AgentConversationStore;
import mailuo.workbench.business.projects.api.ContractProjectAction.Choice;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class ContractProjectActionControllerTests {
  private final String chat = UUID.randomUUID().toString(), turn = UUID.randomUUID().toString();
  private final Ref contract = new Ref("CONTRACT", "source-contract");
  private final ActionDraft draft = new ActionDraft(ActionDraft.CONTRACT_PROJECT,
      Map.of("contractId", contract.id(), "contractTitle", "原轮次合同"));

  @Test void optionsRequireTheOwnedTurnItsSavedDraftAndAllCurrentSourcePermissions() {
    var request = new MockHttpServletRequest();
    request.addHeader("Authorization", "Bearer owner");
    var cases = List.of(new AgentConversation.Turn(turn, null, "查看合同", "答复", null, Instant.EPOCH, List.of(contract)),
        new AgentConversation.Turn(turn, null, "查看合同", "办理", null, Instant.EPOCH, List.of(new Ref("CONTRACT", "other")), draft),
        new AgentConversation.Turn(turn, null, "查看合同", "办理", null, Instant.EPOCH, List.of(contract), draft));
    for (var saved : cases) {
      var controller = controller(saved);
      assertThrows(AgentConversations.Missing.class, () -> controller.options(request, chat, turn));
      assertThrows(AgentConversations.Missing.class, () -> controller.options(request, UUID.randomUUID().toString(), turn));
      assertThrows(AgentConversations.Missing.class, () -> controller.options(request, chat, UUID.randomUUID().toString()));
      var other = new MockHttpServletRequest();
      other.addHeader("Authorization", "Bearer another-employee");
      assertThrows(AgentConversations.Missing.class, () -> controller.options(other, chat, turn));
    }
  }
  private ContractProjectActionController controller(AgentConversation.Turn saved) {
    var stored = new AgentConversation(chat, "会话", Instant.EPOCH, Instant.EPOCH, List.of(saved));
    var store = (AgentConversationStore) Proxy.newProxyInstance(AgentConversationStore.class.getClassLoader(),
        new Class<?>[]{AgentConversationStore.class}, (proxy, method, args) -> {
          if (!method.getName().equals("find")) throw new AssertionError(method);
          return "owner".equals(args[0]) && chat.equals(args[1]) ? Optional.of(stored) : Optional.empty();
        });
    return new ContractProjectActionController(Actor::new, new AgentConversations(store, Clock.systemUTC()),
        new ResourceContexts(List.of(), Clock.systemUTC()), null, null);
  }

  @Test void confirmationCannotOverrideTheSavedSourceContractOrGenerateAProjectWithoutExplicitChoice() {
    var json = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    var valid = """
        {"mode":"CREATE","contractRevision":0,"projectName":"项目","organizationId":"department","confirmed":true}
        """.strip();
    assertEquals("项目", json.readValue(valid, Choice.class).projectName());
    assertThrows(tools.jackson.core.JacksonException.class,
        () -> json.readValue(valid.replace("}", ",\"contractId\":\"another\"}"), Choice.class));
    assertThrows(tools.jackson.core.JacksonException.class,
        () -> json.readValue(valid.replace("true", "false"), Choice.class));
  }
}
