package mailuo.workbench.platform.identity.adapter.in.http;

import mailuo.workbench.platform.identity.api.InvalidSessionException;

public final class BearerSessionToken {
    private BearerSessionToken() {}

    public static String from(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new InvalidSessionException();
        }
        return authorization.substring(7).stripLeading();
    }
}
