package mailuo.workbench.business.crm.application;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import mailuo.workbench.business.crm.api.CustomerDirectory.CompanyMatch;
import mailuo.workbench.business.crm.api.CustomerCard;

final class CompanyNameSuggestion {
  private static final double MINIMUM = 0.75;
  private static final double LEAD_REQUIRED = 0.06;
  private final List<String> names;
  private CompanyMatch best;
  private double bestScore;
  private double runnerUp;

  CompanyNameSuggestion(List<String> candidates) {
    names = candidates.stream().filter(Objects::nonNull).map(CompanyNameSuggestion::key)
        .filter(name -> name.length() >= 2).distinct().toList();
  }

  boolean isEmpty() { return names.isEmpty(); }

  void consider(CompanyMatch company) {
    double score = Stream.concat(Stream.of(company.name()), company.aliases().stream()).filter(Objects::nonNull)
        .map(CompanyNameSuggestion::key).flatMapToDouble(label -> names.stream().mapToDouble(name -> score(name, label)))
        .max().orElse(0);
    if (score > bestScore) {
      runnerUp = bestScore;
      bestScore = score;
      best = company;
    } else if (score > runnerUp) {
      runnerUp = score;
    }
  }

  Optional<CompanyMatch> best() {
    return bestScore >= MINIMUM && (bestScore == 1 ? runnerUp < 1 : bestScore - runnerUp >= LEAD_REQUIRED)
        ? Optional.of(best) : Optional.empty();
  }

  private static String key(String name) {
    return CustomerCard.lookupKey(name).replaceAll("[\\p{P}]", "");
  }

  private static double score(String left, String right) {
    if (left.equals(right)) return 1;
    String leftName = organizationName(left);
    String rightName = organizationName(right);
    if (leftName.length() >= 2 && leftName.equals(rightName)) return 0.97;
    double core = similarity(leftName, rightName);
    return !left.equals(leftName) && !right.equals(rightName) ? core : Math.max(core, similarity(left, right));
  }

  private static double similarity(String left, String right) {
    int shorter = Math.min(left.length(), right.length());
    int longer = Math.max(left.length(), right.length());
    if (shorter < 4 || shorter < longer * MINIMUM) return 0;
    if (left.contains(right) || right.contains(left)) return Math.max(0.85, (double) shorter / longer);
    return 1 - (double) editDistance(left, right) / longer;
  }

  private static String organizationName(String value) {
    return value.replaceFirst("(?:股份有限公司|有限责任公司|有限公司|公司)$", "");
  }

  private static int editDistance(String left, String right) {
    int[] row = new int[right.length() + 1];
    for (int j = 0; j < row.length; j++) row[j] = j;
    for (int i = 1; i <= left.length(); i++) {
      int diagonal = row[0];
      row[0] = i;
      for (int j = 1; j < row.length; j++) {
        int above = row[j];
        row[j] = Math.min(Math.min(row[j - 1], above) + 1,
            diagonal + (left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1));
        diagonal = above;
      }
    }
    return row[right.length()];
  }
}
