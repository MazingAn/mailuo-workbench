package mailuo.workbench.bootstrap.http;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import mailuo.workbench.business.contracts.api.ContractFile.*;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.contracts.application.ContractFollowUps;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.api.ContractLifecycle;
import mailuo.workbench.business.contracts.application.ContractRegistration;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/contracts")
public final class ContractRegisterController {
  public record Registration(String id, String number, String title, String customerId, Long version) {
    @JsonAnySetter
    public void rejectUnknown(String field, Object value) {
      throw new IllegalArgumentException("合同登记仅支持标识、编号、标题、客户及版本字段");
    }
  }

  private final ContractRegistration contracts;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  private final ContractManagement files;
  private final ContractFollowUps followUps;
  private final Clock clock;

  public ContractRegisterController(ContractRegistration contracts, Identity identity,
      WorkstationDirectoryWriter writer, ContractManagement files, ContractFollowUps followUps, Clock clock) {
    this.contracts = contracts;
    this.identity = identity;
    this.writer = writer;
    this.files = files;
    this.followUps = followUps;
    this.clock = clock;
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @PostMapping
  public ContractRecord register(@RequestBody Registration body, HttpServletRequest request) {
    return writer.call(() -> contracts.create(actor(request), body.id(), body.number(), body.title(),
        body.customerId(), body.version()));
  }

  @GetMapping("/{id}")
  public ResponseEntity<ContractRecord> contract(@PathVariable String id, HttpServletRequest request) {
    return ResponseEntity.of(contracts.find(actor(request), id));
  }

  @GetMapping("/access/context") public ContractManagement.Context context(HttpServletRequest request) {
    return files.context(actor(request));
  }
  @PostMapping("/register") public ContractRecord start(@RequestBody Registration body,HttpServletRequest request) {
    return writer.call(() -> {
      var actor = actor(request);
      files.requireRegistration(actor,body.customerId());
      return contracts.create(actor,body.id(),body.number(),body.title(),body.customerId(),body.version());
    });
  }

  @GetMapping public List<Item> list(@RequestParam(defaultValue="0") int offset, @RequestParam(defaultValue="50") int limit,
      @RequestParam(defaultValue="false") boolean review,
      @RequestParam(required=false) ContractLifecycle.Status fulfillmentStatus, HttpServletRequest request) {
    return files.list(actor(request),offset,limit,review,fulfillmentStatus);
  }
  @GetMapping("/ledger")
  public List<Item> ledger(@RequestParam(defaultValue="0") int offset, @RequestParam(defaultValue="50") int limit,
      @RequestParam(required=false) ContractLifecycle.Status fulfillmentStatus, HttpServletRequest request) {
    return files.ledger(actor(request), offset, limit, fulfillmentStatus);
  }
  @GetMapping("/{id}/view") public Item view(@PathVariable String id,HttpServletRequest request) {
    return files.item(actor(request),id);
  }
  @DeleteMapping("/{id}")
  public ResponseEntity<Void> delete(@PathVariable String id, HttpServletRequest request) {
    writer.call(() -> {
      files.delete(actor(request), id, clock.instant());
      return null;
    });
    followUps.contractDeleted(id);
    return ResponseEntity.noContent().build();
  }
  @GetMapping("/{id}/draft") public Draft draft(@PathVariable String id,HttpServletRequest request) {
    return files.draft(actor(request),id);
  }
  @PutMapping("/{id}/draft") public Draft save(@PathVariable String id,@RequestBody Fields fields,HttpServletRequest request) {
    return files.save(actor(request),id,fields);
  }
  @PutMapping(path="/{id}/original",consumes=MediaType.APPLICATION_OCTET_STREAM_VALUE)
  public Draft upload(@PathVariable String id,@RequestParam long revision,@RequestParam String filename,HttpServletRequest request) throws IOException {
    return files.upload(actor(request),id,revision,filename,request.getInputStream());
  }
  @GetMapping("/{id}/original") public void open(@PathVariable String id,@RequestParam long revision,HttpServletRequest request,
      HttpServletResponse response) throws IOException {
    var file = files.open(actor(request),id,revision);
    try (var stream = file.stream()) {
      response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
      response.setContentLengthLong(file.size());
      response.setHeader("X-Content-SHA256",file.sha256());
      response.setHeader("X-Content-Type-Options","nosniff");
      response.setHeader("Cache-Control","no-store");
      response.setHeader("Content-Disposition",ContentDisposition.attachment().filename(file.filename(),StandardCharsets.UTF_8).build().toString());
      stream.transferTo(response.getOutputStream());
    }
  }
  @PostMapping("/{id}/submit") public Item submit(@PathVariable String id,@RequestBody Submission input,HttpServletRequest request) {
    if (!id.equals(input.contractId())) throw new IllegalArgumentException("合同编号与路径不一致");
    return writer.call(() -> files.submit(actor(request),input,null));
  }
  @PostMapping("/{id}/decision") public Item decide(@PathVariable String id,@RequestBody Decision input,HttpServletRequest request) {
    return writer.call(() -> files.decide(actor(request),id,input));
  }
  @GetMapping("/{id}/finance") public Finance finance(@PathVariable String id,HttpServletRequest request) {
    return files.finance(actor(request),id);
  }
  @GetMapping("/{id}/technical") public Technical technical(@PathVariable String id,HttpServletRequest request) {
    return files.technical(actor(request),id);
  }
}
