package io.cliffton.chota.link;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Fail-soft Redis cache. Values are {@code <expiresAtEpochMillis or "-">|<url>} so a hit can be
 * re-checked against the application clock. Redis errors are logged and treated as a miss / no-op.
 */
@Component
public class LinkCache {

	private static final Logger log = LoggerFactory.getLogger(LinkCache.class);
	private static final String PREFIX = "chota:link:";

	private final StringRedisTemplate redis;

	public LinkCache(StringRedisTemplate redis) {
		this.redis = redis;
	}

	public Optional<CachedLink> get(String code) {
		try {
			String value = redis.opsForValue().get(PREFIX + code);
			return value == null ? Optional.empty() : decode(value);
		}
		catch (DataAccessException e) {
			log.warn("Redis get failed for code {}; treating as cache miss: {}", code, e.toString());
			return Optional.empty();
		}
	}

	public void put(String code, String url, Instant expiresAt, Duration ttl) {
		try {
			String expiry = expiresAt == null ? "-" : Long.toString(expiresAt.toEpochMilli());
			redis.opsForValue().set(PREFIX + code, expiry + "|" + url, ttl);
		}
		catch (DataAccessException e) {
			log.warn("Redis put failed for code {}; continuing without cache: {}", code, e.toString());
		}
	}

	private Optional<CachedLink> decode(String value) {
		int sep = value.indexOf('|');
		if (sep < 1) {
			return Optional.empty();
		}
		try {
			String exp = value.substring(0, sep);
			Instant expiresAt = exp.equals("-") ? null : Instant.ofEpochMilli(Long.parseLong(exp));
			return Optional.of(new CachedLink(value.substring(sep + 1), expiresAt));
		}
		catch (NumberFormatException e) {
			return Optional.empty();
		}
	}
}
