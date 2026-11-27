package mailuo.workbench.bootstrap.ops;

import com.mongodb.ConnectionString;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 同一工作站（同一 OS 用户）同一公司库的 web、CLI 与引导共享单写者边界。 文件锁随进程终止由 OS 释放；文件本身没有业务数据、口令或连接串。 */
@Component
public final class WorkstationDirectoryWriter {
  private final Path file;
  private boolean held;

  public WorkstationDirectoryWriter(ConnectionString connection) {
    var key = UUID.nameUUIDFromBytes(connection.getDatabase().getBytes(StandardCharsets.UTF_8));
    this.file =
        Path.of(System.getProperty("java.io.tmpdir"), "mailuo-directory-locks", key + ".lck");
  }

  public void run(Runnable operation) {
    call(() -> {
      operation.run();
      return null;
    });
  }

  public synchronized <T> T call(java.util.function.Supplier<T> operation) {
    if (held) return operation.get();
    try {
      Files.createDirectories(file.getParent());
      try (var channel =
              FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
          var lock = channel.tryLock()) {
        if (lock == null) throw busy();
        held = true;
        try {
          return operation.get();
        } finally {
          held = false;
        }
      }
    } catch (OverlappingFileLockException e) {
      throw busy();
    } catch (IOException e) {
      throw new IllegalStateException("无法取得本机目录写锁，请检查临时目录权限", e);
    }
  }

  private static IllegalStateException busy() {
    return new IllegalStateException("其他工作站进程正在维护目录，请刷新后重试");
  }
}
