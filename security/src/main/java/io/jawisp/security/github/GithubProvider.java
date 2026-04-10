package io.jawisp.security.github;

import java.util.Optional;

import io.jawisp.http.Context;
import io.jawisp.security.SecurityProvider;
import io.jawisp.security.SessionInfo;

public class GithubProvider implements SecurityProvider {

    @Override
    public void login(Context ctx) {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'login'");
    }

    @Override
    public void logout(Context ctx) {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'logout'");
    }

    @Override
    public Optional<SessionInfo> callback(Context ctx) {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'callback'");
    }

    @Override
    public Optional<String> getUserInfo(String userInfoURL, String accessToken) {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'getUserInfo'");
    }

    @Override
    public String toString() {
        return "github";
    }
    
}
