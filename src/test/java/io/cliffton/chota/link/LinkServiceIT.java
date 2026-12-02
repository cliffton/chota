package io.cliffton.chota.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.cliffton.chota.TestcontainersConfig;
import io.cliffton.chota.config.ChotaProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest
@Import({TestcontainersConfig.class, LinkServiceIT.TestClockConfig.class})
class LinkServiceIT {

	static class MutableClock extends Clock {
		private volatile Instant now = Instant.now();

		void reset() {
			now = Instant.now();
		}

		void advance(Duration d) {
			now = now.plus(d);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class TestClockConfig {
		@Bean
		@Primary
		MutableClock testClock() {
			return new MutableClock();
		}
	}

	@Autowired LinkService service;
	@Autowired LinkCache cache;
	@Autowired MutableClock clock;
	@Autowired JdbcTemplate jdbc;
	@Autowired MeterRegistry meters;
	@Autowired StringRedisTemplate redis;
	@Autowired ChotaProperties props;
	@MockitoSpyBean CodeGenerator generator;
	@MockitoSpyBean StringRedisTemplate redisSpy;
	@MockitoSpyBean LinkRepository repository;

	@BeforeEach
	void clean() {
		clock.reset();
		jdbc.update("delete from link");
		Set<String> keys = redis.keys("chota:link:*");
		if (keys != null && !keys.isEmpty()) {
			redis.delete(keys);
		}
	}

	@AfterEach
	void restoreClockAndCache() {
		clock.reset();
		cache.resetBackoff();
	}

	private int rows() {
		return jdbc.queryForObject("select count(*) from link", Integer.class);
	}

	@Test
	void createThenResolve() {
		double createdBefore = meters.counter("chota.links.shortened").count();
		long missesBefore = meters.timer("chota.redirect", "cache", "miss").count();
		long hitsBefore = meters.timer("chota.redirect", "cache", "hit").count();
		LinkView view = service.create("https://example.com", null);
		assertThat(meters.counter("chota.links.shortened").count() - createdBefore).isEqualTo(1.0);
		assertThat(view.code()).hasSize(7);
		assertThat(view.shortUrl()).isEqualTo(URI.create("http://localhost:8080/" + view.code()));
		assertThat(service.resolve(view.code())).isEqualTo(URI.create("https://example.com"));
		assertThat(meters.timer("chota.redirect", "cache", "miss").count() - missesBefore).isEqualTo(1);
		assertThat(service.resolve(view.code())).isEqualTo(URI.create("https://example.com"));
		assertThat(meters.timer("chota.redirect", "cache", "hit").count() - hitsBefore).isEqualTo(1);
		assertThat(service.get(view.code()).code()).isEqualTo(view.code());
	}

	@Test
	void resolveUsesCacheOnSecondCall() {
		String code = service.create("https://example.com", null).code();
		service.resolve(code);
		assertThat(cache.get(code)).isPresent();
		jdbc.update("delete from link");
		assertThat(service.resolve(code)).isEqualTo(URI.create("https://example.com"));
	}

	@Test
	void expiredLinkIsNotServedFromCache() {
		String code = service.create("https://example.com", 1).code();
		service.resolve(code);
		assertThat(cache.get(code)).isPresent();
		clock.advance(Duration.ofDays(1).plusSeconds(1));
		assertThatThrownBy(() -> service.resolve(code)).isInstanceOf(LinkNotFoundException.class);
		assertThatThrownBy(() -> service.get(code)).isInstanceOf(LinkNotFoundException.class);
	}

	@Test
	void cacheTtlIsCappedToTimeToExpiry() {
		String code = service.create("https://example.com", 1).code();
		service.resolve(code);
		Long ttl = redis.getExpire("chota:link:" + code);
		assertThat(ttl).isPositive().isLessThanOrEqualTo(3600L);
		jdbc.update("update link set expires_at = ?::timestamptz where code = ?",
				clock.instant().plusSeconds(30).toString(), code);
		redis.delete("chota:link:" + code);
		service.resolve(code);
		assertThat(redis.getExpire("chota:link:" + code)).isBetween(1L, 30L);
	}

	@Test
	void resolveFallsBackToDatabaseWhenCacheFails() {
		String code = service.create("https://example.com", null).code();
		@SuppressWarnings("unchecked")
		ValueOperations<String, String> broken = mock(ValueOperations.class);
		when(broken.get(any())).thenThrow(new RedisConnectionFailureException("down"));
		doReturn(broken).when(redisSpy).opsForValue();
		doThrow(new RedisConnectionFailureException("down"))
				.when(broken).set(any(), any(), any(Duration.class));

		assertThat(service.resolve(code)).isEqualTo(URI.create("https://example.com"));
		verify(broken, times(1)).get(any());
		// within the backoff window Redis is not touched at all, not even by put
		assertThat(service.resolve(code)).isEqualTo(URI.create("https://example.com"));
		assertThat(service.create("https://example.org", null).code()).hasSize(7);
		verify(broken, times(1)).get(any());
		verify(broken, never()).set(any(), any(), any(Duration.class));
		// after the window Redis is tried again
		clock.advance(Duration.ofSeconds(6));
		assertThat(service.resolve(code)).isEqualTo(URI.create("https://example.com"));
		verify(broken, times(2)).get(any());
	}

	@Test
	void createRetriesOnCollision() {
		String existing = service.create("https://example.com", null).code();
		int before = rows();
		clearInvocations(generator);
		doReturn(existing).doReturn("zzzzzz1").when(generator).next();
		LinkView view = service.create("https://example.org", null);
		assertThat(view.code()).isEqualTo("zzzzzz1");
		assertThat(rows()).isEqualTo(before + 1);
		verify(generator, times(2)).next();
	}

	@Test
	void createDoesNotRetryOtherIntegrityViolations() {
		DataIntegrityViolationException otherConstraint = new DataIntegrityViolationException("other",
				new ConstraintViolationException("duplicate key", new SQLException("duplicate key", "23505"),
						"some_other_uk"));
		DataIntegrityViolationException noConstraint = new DataIntegrityViolationException("not null");
		for (DataIntegrityViolationException e : List.of(otherConstraint, noConstraint)) {
			clearInvocations(generator);
			doThrow(e).when(repository).saveAndFlush(any());
			assertThatThrownBy(() -> service.create("https://example.org", null)).isSameAs(e);
			verify(generator, times(1)).next();
		}
	}

	@Test
	void createGivesUpAfterMaxRetries() {
		String existing = service.create("https://example.com", null).code();
		int before = rows();
		clearInvocations(generator);
		doReturn(existing).when(generator).next();
		assertThatThrownBy(() -> service.create("https://example.org", null))
				.isInstanceOf(CodeSpaceExhaustedException.class);
		assertThat(rows()).isEqualTo(before);
		verify(generator, times(props.maxCreateAttempts())).next();
	}

	@Test
	void rejectsTtlOutOfRange() {
		assertThatThrownBy(() -> service.create("https://example.com", 0))
				.isInstanceOf(InvalidTtlException.class);
		assertThatThrownBy(() -> service.create("https://example.com", 366))
				.isInstanceOf(InvalidTtlException.class);
	}
}
