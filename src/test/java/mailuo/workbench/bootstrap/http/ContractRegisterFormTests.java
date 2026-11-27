package mailuo.workbench.bootstrap.http;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionSource;
import mailuo.workbench.business.crm.api.CustomerGraph;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class ContractRegisterFormTests {
  @Test
  void desktopUploadMayOmitTheLegacyTextFlagBeforeTheCustomerIsKnown() throws Exception {
    var mapper = JsonMapper.builder().build();
    var json = """
        {"customerId":null,"filename":"合同.pdf","instruction":""}
        """;
    var bytes = json.getBytes(StandardCharsets.UTF_8);
    var request = new MockHttpServletRequest("POST", "/api/v1/contracts/intake/extractions");
    request.addHeader("Authorization", "Bearer test-session");
    request.setContentType("application/octet-stream");
    request.setContent(ByteBuffer.allocate(Integer.BYTES + bytes.length + 1)
        .putInt(bytes.length).put(bytes).put((byte) 1).array());
    var controller = new ContractIntakeController(null, ignored -> new Actor("employee"), null, mapper);
    assertNotNull(controller.extractFile(request, new MockHttpServletResponse()));
    assertFalse(mapper.readValue(json, ExtractionSource.class).includeText());
    assertTrue(mapper.readValue("""
        {"customerId":"customer","filename":"合同.pdf","includeText":true}
        """, ExtractionSource.class).includeText());
  }

  @Test
  void onlyPeopleExposeCurrentAvailability() {
    var mapper = JsonMapper.builder().build();
    for (var available : java.util.List.of(true, false)) {
      var person = new CustomerGraph.Node(CustomerGraph.NodeType.PERSON, "P", "人员", available);
      var json = mapper.valueToTree(person);
      assertTrue(json.has("availableForCustomer"));
      org.junit.jupiter.api.Assertions.assertEquals(available, json.get("availableForCustomer").asBoolean());
    }
    for (var type : java.util.List.of(CustomerGraph.NodeType.CUSTOMER, CustomerGraph.NodeType.CONTRACT))
      assertFalse(mapper.valueToTree(new CustomerGraph.Node(type, "id", "名称", null)).has("availableForCustomer"));
  }

  @Test
  void extraContractContentAndClientSuppliedGraphEdgesAreRejected() {
    var mapper = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    for (var extra : java.util.List.of("amount", "content", "pdf"))
      assertThrows(JacksonException.class, () -> mapper.readValue("{\"" + extra + "\":1}",
          ContractRegisterController.Registration.class));
    assertThrows(JacksonException.class, () -> mapper.readValue("{\"edges\":[]}",
        CustomerRelationshipController.StaffUpdate.class));
  }
}
