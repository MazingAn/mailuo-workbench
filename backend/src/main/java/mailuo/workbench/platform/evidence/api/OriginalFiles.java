package mailuo.workbench.platform.evidence.api;

import java.io.IOException;
import java.io.InputStream;

/** 供可信业务用例保存或校验原件。调用者核验当前访问权并关闭其使用的流。 */
public interface OriginalFiles {
  OriginalBlob put(InputStream source) throws IOException;

  InputStream openVerified(OriginalBlob blob) throws IOException;
}
