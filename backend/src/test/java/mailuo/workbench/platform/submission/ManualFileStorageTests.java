package mailuo.workbench.platform.submission;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClients;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import mailuo.workbench.platform.evidence.adapter.out.fs.FileOriginalStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.submission.adapter.out.mongo.MongoFileSubmissions;
import mailuo.workbench.platform.submission.api.ManualFiles;
import mailuo.workbench.platform.submission.application.ManualFileService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

class ManualFileStorageTests {
  private static final String SHA_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
  @TempDir Path originals;

  @Test
  void verifiesKnownBytesAndRejectsAChangedOriginal() throws Exception {
    var files = new FileOriginalStore(originals);
    var blob = files.put(bytes("abc"));
    assertEquals(SHA_ABC, blob.sha256());
    assertEquals(3, blob.size());
    assertEquals(blob, files.put(bytes("abc")));
    Files.writeString(originals.resolve(blob.sha256()), "bad");
    assertThrows(IOException.class, () -> files.openVerified(blob));
    assertThrows(IOException.class, () -> files.put(bytes("abc")));
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "MAILUO_FILE_TEST_MONGO", matches = ".+")
  void concurrentSubmissionsSurviveRestartAndReadsUseCurrentOwnerAndGrant() throws Exception {
    String name = "mailuo_qa_files_" + UUID.randomUUID().toString().replace("-", "");
    var clock = Clock.systemUTC();
    // 各次请求传入服务端已解析的权限快照；这些账号使用 SELF 范围。
    var access = new AccessControl(null, null, clock);
    var alice = employee("alice", "files.submit", "files.read");
    var bob = employee("bob", "files.submit", "files.read");
    try (var client = MongoClients.create(System.getenv("MAILUO_FILE_TEST_MONGO"))) {
      var db = client.getDatabase(name);
      try {
        var store = new MongoFileSubmissions(db);
        store.initializeIndexes();
        var files = new ManualFileService(store, new FileOriginalStore(originals), access, clock);
        assertThrows(AccessDenied.class, () -> submit(files, employee("alice", "files.read"), "key", "abc"));
        var start = new CountDownLatch(1);
        ManualFiles.FileReceipt winner;
        try (var pool = Executors.newFixedThreadPool(2)) {
          var left = pool.submit(() -> { start.await(); return submit(files, alice, "key", "abc"); });
          var right = pool.submit(() -> { start.await(); return submit(files, alice, "key", "abc"); });
          start.countDown();
          winner = left.get();
          assertEquals(winner, right.get());
        }
        assertEquals(SHA_ABC, winner.sha256());
        assertEquals(1, db.getCollection("manual_file_revisions").countDocuments());
        var restarted = new ManualFileService(new MongoFileSubmissions(db), new FileOriginalStore(originals), access, clock);
        assertEquals(winner, restarted.byRequest(alice, "manual", 1, "key"));
        assertEquals(winner, restarted.receipt(alice, winner.receiptId()));
        assertEquals(winner, submit(restarted, employee("alice", "files.read"), "key", "abc"));
        assertThrows(ManualFiles.Conflict.class, () -> submit(restarted, alice, "key", "abcd"));
        assertThrows(ManualFiles.Conflict.class,
            () -> restarted.submit(alice, "manual", 1, "key", "different.txt", bytes("abc")));
        assertThrows(ManualFiles.Missing.class, () -> restarted.receipt(bob, winner.receiptId()));
        assertThrows(ManualFiles.Missing.class, () -> restarted.open(bob, winner.fileId()));
        var revoked = employee("alice", "files.submit");
        assertThrows(ManualFiles.Missing.class, () -> restarted.byRequest(revoked, "manual", 1, "key"));
        assertThrows(ManualFiles.Missing.class, () -> restarted.open(revoked, winner.fileId()));
        assertThrows(ManualFiles.Missing.class, () -> submit(restarted, revoked, "key", "abc"));
        assertNotEquals(winner.fileId(), submit(restarted, bob, "key", "abc").fileId());
        assertNotEquals(winner.fileId(), submit(restarted, alice, "key2", "abc").fileId());
        assertNotEquals(winner.fileId(), restarted.submit(alice, "other", 1, "key", "same.txt", bytes("abc")).fileId());
        try (var opened = restarted.open(alice, winner.fileId())) {
          assertArrayEquals("abc".getBytes(StandardCharsets.UTF_8), opened.stream().readAllBytes());
        }
        assertThrows(IllegalStateException.class, () -> store.checkPersonDeletion("alice"));
      } finally {
        db.drop();
      }
    }
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "MAILUO_FILE_TEST_MONGO", matches = ".+")
  void taggedFilesRequireEveryCurrentLabelAlongsideExistingOwnerAndActionChecks() throws Exception {
    var clock = Clock.systemUTC();
    var access = new AccessControl(null, null, clock);
    var technical = Set.of(ContentLabel.TECHNICAL);
    var both = Set.of(ContentLabel.TECHNICAL, ContentLabel.FINANCE);
    var granted = new AtomicReference<>(technical);
    var owner = employee("owner", "files.submit", "files.read");
    try (var client = MongoClients.create(System.getenv("MAILUO_FILE_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_labels_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var store = new MongoFileSubmissions(db);
        store.initializeIndexes();
        var files = new ManualFileService(store, new FileOriginalStore(originals), access,
            (actor, labels) -> granted.get().containsAll(labels), clock);
        assertThrows(AccessDenied.class,
            () -> files.submit(owner, "manual", 1, "mixed", "a.txt", bytes("abc"), both));
        assertEquals(0, db.getCollection("manual_file_revisions").countDocuments());
        granted.set(both);
        var receipt = files.submit(owner, "manual", 1, "mixed", "a.txt", bytes("abc"), both);
        assertEquals(both, receipt.labels());
        assertEquals(receipt, files.receipt(owner, receipt.receiptId()));
        assertEquals(receipt, files.byRequest(owner, "manual", 1, "mixed"));
        assertEquals(receipt, files.submit(owner, "manual", 1, "mixed", "a.txt", bytes("abc"), both));
        assertThrows(ManualFiles.Conflict.class,
            () -> files.submit(owner, "manual", 1, "mixed", "a.txt", bytes("abc"), technical));
        try (var opened = files.open(owner, receipt.fileId())) {
          assertEquals("abc", new String(opened.stream().readAllBytes(), StandardCharsets.UTF_8));
        }
        var other = new Actor("other", true);
        assertThrows(ManualFiles.Missing.class, () -> files.receipt(other, receipt.receiptId()));
        assertThrows(ManualFiles.Missing.class, () -> files.open(other, receipt.fileId()));
        assertThrows(ManualFiles.Missing.class, () -> files.byRequest(other, "manual", 1, "mixed"));
        granted.set(technical);
        assertThrows(ManualFiles.Missing.class, () -> files.receipt(owner, receipt.receiptId()));
        assertThrows(ManualFiles.Missing.class, () -> files.open(owner, receipt.fileId()));
        assertThrows(ManualFiles.Missing.class, () -> files.byRequest(owner, "manual", 1, "mixed"));
        assertThrows(ManualFiles.Missing.class,
            () -> files.submit(owner, "manual", 1, "mixed", "a.txt", bytes("abc"), both));
        assertThrows(ManualFiles.Missing.class,
            () -> files.submit(owner, "manual", 1, "mixed", "a.txt", bytes("abc")));
        var legacy = submit(files, owner, "legacy", "abc");
        db.getCollection("manual_file_revisions").updateOne(
            com.mongodb.client.model.Filters.eq("_id", legacy.receiptId()), com.mongodb.client.model.Updates.unset("labels"));
        assertEquals(legacy, files.receipt(owner, legacy.receiptId()));
        assertEquals(legacy, submit(files, owner, "legacy", "abc"));
        assertThrows(ManualFiles.Missing.class, () -> files.receipt(other, legacy.receiptId()));
      } finally {
        db.drop();
      }
    }
  }

  private static ManualFiles.FileReceipt submit(ManualFiles files, Actor actor, String key, String value) throws IOException {
    return files.submit(actor, "manual", 1, key, "same.txt", bytes(value));
  }

  private static Actor employee(String id, String... actions) {
    Set<String> permissions = Set.of(actions);
    return new Actor(id, false, permissions, List.of(new Actor.Authority(permissions, AccessGrant.Scope.SELF, Set.of())));
  }

  private static ByteArrayInputStream bytes(String value) {
    return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
  }
}
