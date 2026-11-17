package dev.fantik.config;

import java.util.List;

import dev.fantik.web.PlayerArgumentResolver;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

	private final PlayerArgumentResolver playerResolver;

	public WebConfig(PlayerArgumentResolver playerResolver) {
		this.playerResolver = playerResolver;
	}

	@Override
	public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
		resolvers.add(playerResolver);
	}
}
