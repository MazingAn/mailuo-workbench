package mailuo.workbench.platform.identity.port.out;

import mailuo.workbench.platform.identity.api.Actor;
import java.time.Instant;
import java.util.Optional;

public interface IdentityStore {
    record Account(String employeeId, String username, String passwordHash, boolean enabled, String version) {
        @Override public String toString() { return "Account[employeeId=" + employeeId + "]"; }
    }
    record Session(String employeeId, String accountVersion, Instant expiresAt) {}

    void createAccount(Account account);
    Optional<Account> findByUsername(String username);
    boolean isCurrentAccount(String employeeId, String version);
    default Optional<Actor> findCurrentActor(String employeeId, String version) {
        return isCurrentAccount(employeeId, version) ? Optional.of(new Actor(employeeId)) : Optional.empty();
    }
    void setEnabled(String employeeId, boolean enabled);
    void saveSession(String tokenHash, Session session);
    Optional<Session> findSession(String tokenHash);
    void removeSession(String tokenHash);
}
