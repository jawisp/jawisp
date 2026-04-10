package io.jawisp.security.github;

import io.jawisp.plugin.PluginFactory;
import io.jawisp.security.SecurityProvider;

public class GithubProviderPlugin  implements PluginFactory<SecurityProvider> {

    @Override
    public String getName() {
        return "github";
    }

    @Override
    public SecurityProvider create() {
        return new GithubProvider();
    }
    
}
