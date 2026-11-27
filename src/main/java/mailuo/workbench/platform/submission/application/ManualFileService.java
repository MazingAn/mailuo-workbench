package mailuo.workbench.platform.submission.application;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.api.ContentLabelPolicy;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.submission.api.CommandMeta;
import mailuo.workbench.platform.submission.api.ManualFiles;
import mailuo.workbench.platform.submission.api.Receipt;
import mailuo.workbench.platform.submission.port.out.FileSubmissionStore;
import mailuo.workbench.platform.submission.port.out.FileSubmissionStore.Revision;
import mailuo.workbench.platform.submission.port.out.FileSubmissionStore.Scope;

public final class ManualFileService implements ManualFiles {
  private final FileSubmissionStore revisions;
  private final OriginalFiles originals;
  private final ResourceAccess access;
  private final ContentLabelPolicy labelAccess;
  private final Clock clock;

  public ManualFileService(FileSubmissionStore revisions, OriginalFiles originals,
      ResourceAccess access, Clock clock) {
    this(revisions, originals, access, (actor, labels) -> labels.isEmpty(), clock);
  }

  public ManualFileService(FileSubmissionStore revisions, OriginalFiles originals,
      ResourceAccess access, ContentLabelPolicy labelAccess, Clock clock) {
    this.revisions = revisions;
    this.originals = originals;
    this.access = access;
    this.labelAccess = labelAccess;
    this.clock = clock;
  }

  @Override
  public FileReceipt submit(Actor actor, String sopId, long sopVersion, String requestKey,
      String fileName, InputStream bytes, Set<ContentLabel> labels) throws IOException {
    var submittedLabels = Set.copyOf(labels);
    Scope scope = scope(actor, sopId, sopVersion, requestKey);
    if (!validText(fileName, 255) || fileName.equals(".") || fileName.equals("..")
        || fileName.contains("/") || fileName.contains("\\")) {
      throw new IllegalArgumentException("请提供有效的文件名，最多 255 个字符");
    }
    if (bytes == null) throw new IllegalArgumentException("缺少文件内容");
    var existing = revisions.byRequest(scope);
    if (existing.isPresent()) {
      return readSubmission(actor, existing.get(), fileName, bytes, submittedLabels);
    }
    access.require(actor, "files.submit", null, actor.employeeId());
    if (!covers(actor, submittedLabels)) throw new AccessDenied();
    OriginalBlob original = originals.put(bytes);
    var command = new CommandMeta(scope.commandKey(), 0, "manual-file/1", original.sha256());
    var receipt = new Receipt(UUID.randomUUID().toString(), command, 1, Instant.ofEpochMilli(clock.millis()));
    var candidate = new Revision(scope, receipt, UUID.randomUUID().toString(), fileName, original, submittedLabels);
    var winner = revisions.insertOrGet(candidate);
    if (winner.receipt().receiptId().equals(receipt.receiptId())) return winner.view();
    requireRead(actor, winner);
    checkMetadata(winner, fileName, submittedLabels);
    return replay(winner, original);
  }

  @Override
  public FileReceipt readSubmission(Actor actor, String sopId, long sopVersion, String requestKey,
      String fileName, InputStream bytes, Set<ContentLabel> labels) throws IOException {
    var revision = revisions.byRequest(scope(actor, sopId, sopVersion, requestKey)).orElseThrow(Missing::new);
    return readSubmission(actor, revision, fileName, bytes, labels);
  }

  private FileReceipt readSubmission(Actor actor, Revision revision, String fileName, InputStream bytes,
      Set<ContentLabel> labels) throws IOException {
    requireRead(actor, revision);
    checkMetadata(revision, fileName, labels);
    return replay(revision, fingerprint(bytes));
  }

  @Override
  public FileReceipt receipt(Actor actor, String receiptId) {
    var revision = revisions.byReceipt(actor.employeeId(), receiptId).orElseThrow(Missing::new);
    requireRead(actor, revision);
    return revision.view();
  }

  @Override
  public FileReceipt byRequest(Actor actor, String sopId, long sopVersion, String requestKey) {
    var revision = revisions.byRequest(scope(actor, sopId, sopVersion, requestKey)).orElseThrow(Missing::new);
    requireRead(actor, revision);
    return revision.view();
  }

  @Override
  public OpenedFile open(Actor actor, String fileId) throws IOException {
    var revision = revisions.byFile(actor.employeeId(), fileId).orElseThrow(Missing::new);
    requireRead(actor, revision);
    return new OpenedFile(revision.view(), originals.openVerified(revision.original()));
  }

  private void requireRead(Actor actor, Revision revision) {
    if (!access.permits(actor, "files.read", null, actor.employeeId()) || !covers(actor, revision.labels()))
      throw new Missing();
  }

  private boolean covers(Actor actor, Set<ContentLabel> labels) {
    return labels.isEmpty() || labelAccess.covers(actor, labels);
  }

  private static Scope scope(Actor actor, String sopId, long sopVersion, String requestKey) {
    if (!validText(sopId, 256) || sopVersion < 1) throw new IllegalArgumentException("无效的 SOP 版本");
    if (!validText(requestKey, 200)) throw new IllegalArgumentException("请提供有效的请求键，最多 200 个字符");
    return new Scope(actor.employeeId(), sopId, sopVersion, requestKey);
  }

  private static boolean validText(String value, int limit) {
    return value != null && !value.isBlank() && value.length() <= limit
        && value.chars().noneMatch(Character::isISOControl);
  }

  private static void checkMetadata(Revision existing, String fileName, Set<ContentLabel> labels) {
    if (!existing.fileName().equals(fileName) || !existing.labels().equals(labels)) throw new Conflict();
  }

  private static FileReceipt replay(Revision existing, OriginalBlob original) {
    if (!existing.original().equals(original)) throw new Conflict();
    return existing.view();
  }

  private static OriginalBlob fingerprint(InputStream bytes) throws IOException {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      long length = new DigestInputStream(bytes, digest).transferTo(OutputStream.nullOutputStream());
      return new OriginalBlob(HexFormat.of().formatHex(digest.digest()), length);
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
