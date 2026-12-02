package io.cliffton.chota.link;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Fail-soft Redis cache. Values are {@code <expiresAtEpochMillis or "-">|<url>} so a hit can be
 * re-checked against the application clock. Redis errors are logged and treated as a miss / no-op,
 * and after a failure Redis is skipped entirely for {@link #BACKOFF} so a dead Redis does not add
 * its client timeout to every request.
 */
@Component
public class LinkCache {

	private static final Logger log = LoggerFactory.getLogger(LinkCache.class);
	private static final String PREFIX = "chota:link:";

	static final Duration BACKOFF = Duration.ofSeconds(5);

	private final StringRedisTemplate redis;
	private final Clock clock;
	/** Epoch millis until which Redis is bypassed; 0 when Redis is in use. */
	private final AtomicLong bypassUntil = new AtomicLong();

	public LinkCache(StringRedisTemplate redis, Clock clock) {
		this.redis = redis;
		this.clock = clock;
	}

	private boolean bypassed() {
		long until = bypassUntil.get();
		if (until == 0) {
			return false;
		}
		if (clock.millis() < until) {
			return true;
		}
		if (bypassUntil.compareAndSet(until, 0)) {
			log.info("Retrying Redis after backoff");
		}
		return false;
	}

	private void startBypass(DataAccessException e) {
		if (bypassUntil.getAndSet(clock.millis() + BACKOFF.toMillis()) == 0) {
			log.warn("Redis failed; bypassing the cache for {}: {}", BACKOFF, e.toString());
		}
	}

	/** Ends any backoff window immediately. For tests that simulate a Redis failure. */
	void resetBackoff() {
		bypassUntil.set(0);
	}

	public Optional<CachedLink> get(String code) {
		if (bypassed()) {
			return Optional.empty();
		}
		try {
			String value = redis.opsForValue().get(PREFIX + code);
			return value == null ? Optional.empty() : decode(value);
		}
		catch (DataAccessException e) {
			startBypass(e);
			return Optional.empty();
		}
	}

	public void put(String code, String url, Instant expiresAt, Duration ttl) {
		if (bypassed()) {
			return;
		}
		try {
			String expiry = expiresAt == null ? "-" : Long.toString(expiresAt.toEpochMilli());
			redis.opsForValue().set(PREFIX + code, expiry + "|" + url, ttl);
		}
		catch (DataAccessException e) {
			startBypass(e);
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
