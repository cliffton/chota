package io.cliffton.chota.link;

import io.cliffton.chota.config.ChotaProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
public class LinkService {

	private static final Logger log = LoggerFactory.getLogger(LinkService.class);
	/** The unique index on {@code link.code}, from V1__create_link.sql. */
	static final String CODE_CONSTRAINT = "link_code_uk";
	private static final String UNIQUE_VIOLATION = "23505";

	private final LinkRepository repository;
	private final LinkCache cache;
	private final CodeGenerator codes;
	private final UrlValidator validator;
	private final ChotaProperties props;
	private final Clock clock;
	private final MeterRegistry meters;

	public LinkService(LinkRepository repository, LinkCache cache, CodeGenerator codes,
			UrlValidator validator, ChotaProperties props, Clock clock,
			MeterRegistry meters) {
		this.repository = repository;
		this.cache = cache;
		this.codes = codes;
		this.validator = validator;
		this.props = props;
		this.clock = clock;
		this.meters = meters;
	}

	// Deliberately not @Transactional: each saveAndFlush runs in its own transaction, so a
	// unique-key violation on one attempt cannot poison the retry.
	public LinkView create(String rawUrl, Integer ttlDays) {
		if (ttlDays != null && (ttlDays < 1 || ttlDays > props.maxTtlDays())) {
			throw new InvalidTtlException(props.maxTtlDays());
		}
		String url = validator.validate(rawUrl).toString();
		// Postgres stores microseconds; truncating to millis makes POST and GET responses agree.
		Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		Instant expiresAt = ttlDays == null ? null : now.plus(ttlDays, ChronoUnit.DAYS);

		int attempts = props.maxCreateAttempts();
		for (int i = 1; i <= attempts; i++) {
			String code = codes.next();
			try {
				LinkView view = toView(repository.saveAndFlush(Link.of(code, url, now, expiresAt)));
				meters.counter("chota.links.shortened").increment();
				return view;
			}
			catch (DataIntegrityViolationException e) {
				if (!isCodeCollision(e)) {
					throw e;
				}
				log.debug("Code {} already taken (attempt {} of {}); drawing another", code, i, attempts);
			}
		}
		throw new CodeSpaceExhaustedException(attempts);
	}

	/** True only for a unique violation of {@link #CODE_CONSTRAINT}; any other violation is a real error. */
	private static boolean isCodeCollision(DataIntegrityViolationException e) {
		for (Throwable t = e.getCause(); t != null; t = t.getCause()) {
			if (t instanceof ConstraintViolationException cve) {
				return UNIQUE_VIOLATION.equals(cve.getSQLState())
						&& CODE_CONSTRAINT.equalsIgnoreCase(cve.getConstraintName());
			}
		}
		return false;
	}

	public LinkView get(String code) {
		Link link = repository.findByCode(code).orElseThrow(() -> new LinkNotFoundException(code));
		if (link.isExpired(clock.instant())) {
			throw new LinkNotFoundException(code);
		}
		return toView(link);
	}

	public URI resolve(String code) {
		Timer.Sample sample = Timer.start(meters);
		String cacheResult = "miss";
		try {
			Optional<CachedLink> hit = cache.get(code);
			if (hit.isPresent() && !hit.get().isExpired(clock.instant())) {
				cacheResult = "hit";
				return URI.create(hit.get().url());
			}
			return resolveFromDatabase(code);
		}
		finally {
			sample.stop(meters.timer("chota.redirect", "cache", cacheResult));
		}
	}

	private URI resolveFromDatabase(String code) {
		Instant now = clock.instant();
		Link link = repository.findByCode(code).orElseThrow(() -> new LinkNotFoundException(code));
		if (link.isExpired(now)) {
			throw new LinkNotFoundException(code);
		}
		Duration ttl = props.cacheTtl();
		if (link.getExpiresAt() != null) {
			Duration untilExpiry = Duration.between(now, link.getExpiresAt());
			if (untilExpiry.compareTo(ttl) < 0) {
				ttl = untilExpiry;
			}
		}
		if (ttl.isPositive()) {
			cache.put(code, link.getUrl(), link.getExpiresAt(), ttl);
		}
		return URI.create(link.getUrl());
	}

	private LinkView toView(Link link) {
		String base = props.baseUrl().toString();
		if (base.endsWith("/")) {
			base = base.substring(0, base.length() - 1);
		}
		return new LinkView(link.getCode(), URI.create(base + "/" + link.getCode()),
				URI.create(link.getUrl()), link.getCreatedAt(), link.getExpiresAt());
	}
}
