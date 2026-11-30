package mailuo.workbench.platform.approval.application;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import mailuo.workbench.platform.approval.api.Approvals.*;
import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.approval.port.out.ApprovalStore;
import java.util.Optional;
import java.util.function.Function;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;

public final class ApprovalUnits {
  public static final SopDefinition.Step REVIEW = new SopDefinition.Step("approval.review", 1);
  public static final WorkUnit.Contract<Approved> APPROVED = new WorkUnit.Contract<>("approved-work-item.v1", Approved.class);
  private static final WorkUnit.Contract<Handoff> HANDOFF = new WorkUnit.Contract<>("handoff.v1", Handoff.class);

  private ApprovalUnits() {}

  public static WorkUnit<WorkItem, Approved> review(ApprovalStore store, Function<String, Optional<String>> homeOrganization, Clock clock) {
    return WorkUnit.approval(REVIEW.unitId(), REVIEW.version(), "人工审核", WorkItem.INPUT, APPROVED,
        (context, item) -> {
          var owner = context.actor().employeeId();
          var candidate = new Request(UUID.randomUUID().toString(), context.sopId(), context.sopVersion(),
              context.stepIndex(), REVIEW.unitId(), REVIEW.version(), owner, homeOrganization.apply(owner).orElse(null),
              Instant.ofEpochMilli(clock.millis()), item, Status.PENDING, null, null, null, null);
          var saved = store.insertOrGet(candidate);
          if (!saved.item().equals(item)) throw new IllegalStateException("同一请求键已用于不同的送审材料");
          return saved;
        });
  }

  public static WorkUnit<Approved, Handoff> handoff() {
    return WorkUnit.pure("workflow.handoff", 1, "整理获批交接材料", APPROVED, HANDOFF, approved -> {
      var item = approved.item();
      return new Handoff(approved.approvalId(), approved.approvedBy(), approved.approvedAt(), approved.reason(),
          item.title(), item.goal(), item.annotation(), item.nextAgent(), item.prompt(), item.attachments(), digest(item));
    });
  }

  private static String digest(WorkItem item) {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      field(digest, item.requestKey());
      field(digest, item.title());
      field(digest, item.goal());
      field(digest, item.annotation());
      digest.update(ByteBuffer.allocate(4).putInt(item.attachments().size()).array());
      for (var ref : item.attachments()) {
        field(digest, ref.domain());
        field(digest, ref.id());
        digest.update(ByteBuffer.allocate(8).putLong(ref.version()).array());
      }
      field(digest, item.nextAgent());
      field(digest, item.prompt());
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException(unavailable);
    }
  }

  private static void field(MessageDigest digest, String value) {
    byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
    digest.update(ByteBuffer.allocate(4).putInt(utf8.length).array());
    digest.update(utf8);
  }
}
