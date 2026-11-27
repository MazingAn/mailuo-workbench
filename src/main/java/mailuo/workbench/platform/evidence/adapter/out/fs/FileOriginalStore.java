package mailuo.workbench.platform.evidence.adapter.out.fs;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import mailuo.workbench.platform.evidence.port.out.OriginalStore;

/** 服务账号私有目录；使用同卷硬链接将已同步的完整文件原子发布到摘要名。 */
public final class FileOriginalStore implements OriginalStore {
    private final Path root;

    public FileOriginalStore(Path root) throws IOException {
        this.root = Files.createDirectories(root).toRealPath();
    }

    @Override
    public OriginalBlob put(InputStream source) throws IOException {
        Path pending = Files.createTempFile(root, ".pending-", ".tmp");
        try {
            OriginalBlob blob;
            try (FileChannel file = FileChannel.open(pending, StandardOpenOption.WRITE)) {
                blob = transferAndDigest(source, Channels.newOutputStream(file));
                file.force(true);
            }
            try {
                Files.createLink(root.resolve(blob.sha256()), pending);
            } catch (FileAlreadyExistsException existing) {
                // 并发写入相同内容可复用；同名原件损坏必须报错。
                openVerified(blob).close();
            }
            return blob;
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    @Override
    public InputStream openVerified(OriginalBlob blob) throws IOException {
        Path path = root.resolve(blob.sha256());
        FileChannel file = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        try {
            InputStream stream = Channels.newInputStream(file);
            OriginalBlob actual = transferAndDigest(stream, OutputStream.nullOutputStream());
            if (!actual.equals(blob)) {
                throw new IOException("Original does not match its recorded SHA-256 and size");
            }
            file.position(0);
            return stream;
        } catch (IOException | RuntimeException failure) {
            file.close();
            throw failure;
        }
    }

    private static OriginalBlob transferAndDigest(InputStream source, OutputStream target) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        long size = new DigestInputStream(source, digest).transferTo(target);
        return new OriginalBlob(HexFormat.of().formatHex(digest.digest()), size);
    }
}
