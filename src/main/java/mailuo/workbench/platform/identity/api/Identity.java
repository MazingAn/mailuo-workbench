package mailuo.workbench.platform.identity.api;

public interface Identity {
    Actor currentActor(String bearerToken);
}
