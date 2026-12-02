package io.cliffton.chota.link;

import java.time.Instant;

/** What the cache stores per code: the target URL and its expiry (null = never). */
public record CachedLink(String url, Instant expiresAt) {

	boolean isExpired(Instant now) {
		return expiresAt != null && !expiresAt.isAfter(now);
	}
}
