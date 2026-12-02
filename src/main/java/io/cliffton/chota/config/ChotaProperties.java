package io.cliffton.chota.config;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "chota")
public record ChotaProperties(
		URI baseUrl,
		int codeLength,
		Duration cacheTtl,
		int maxTtlDays,
		int maxCollisionRetries) {
}
