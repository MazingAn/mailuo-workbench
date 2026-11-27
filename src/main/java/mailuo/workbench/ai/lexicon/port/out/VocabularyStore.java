package mailuo.workbench.ai.lexicon.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.ai.lexicon.api.Vocabulary.Entry;
import mailuo.workbench.ai.lexicon.api.Vocabulary.Term;

public interface VocabularyStore {
  record Snapshot(String cursor, String owner, String authorization, Instant expiresAt, List<Term> terms) {}
  Optional<Snapshot> snapshot(String cursor, String owner, Instant now);
  void remember(Snapshot snapshot);
  List<Entry> entries();
  Optional<Entry> entry(String id);
  boolean save(String id, long expectedVersion, Entry entry);
}
