package io.cliffton.chota.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.cliffton.chota.config.ChotaProperties;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class UrlValidatorTest {

	private final UrlValidator validator = new UrlValidator(
			new ChotaProperties(URI.create("http://localhost:8080"), Duration.ofHours(1), 365, 5));

	private static String urlOfLength(int length) {
		String prefix = "https://x.com/";
		return prefix + "a".repeat(length - prefix.length());
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"javascript:alert(1)",
			"data:text/html,hi",
			"ftp://x.com",
			"/relative",
			"http://",
			"",
			"   ",
			"https://example.com/a b",
			"http://localhost:8080/aB3xY9z",
			"HTTP://LOCALHOST:8080/x"
	})
	void rejectsInvalidUrls(String raw) {
		assertThatThrownBy(() -> validator.validate(raw)).isInstanceOf(InvalidUrlException.class);
	}

	@Test
	void rejectsOverlongUrl() {
		String url = urlOfLength(2049);
		assertThat(url).hasSize(2049);
		assertThatThrownBy(() -> validator.validate(url))
				.isInstanceOf(InvalidUrlException.class)
				.hasMessageContaining("2048");
	}

	@Test
	void rejectsNull() {
		assertThatThrownBy(() -> validator.validate(null)).isInstanceOf(InvalidUrlException.class);
	}

	@Test
	void acceptsMaxLengthUrl() {
		String url = urlOfLength(2048);
		assertThat(url).hasSize(2048);
		assertThat(validator.validate(url)).hasToString(url);
	}

	@Test
	void trimsInput() {
		assertThat(validator.validate(" https://example.com/a ")).hasToString("https://example.com/a");
	}

	@Test
	void lowerCasesScheme() {
		URI uri = validator.validate("HTTPS://Example.com/x");
		assertThat(uri.getScheme()).isEqualTo("https");
		assertThat(uri.getHost()).isEqualTo("Example.com");
	}

	@Test
	void percentEncodesNonAsciiCharacters() {
		assertThat(validator.validate("https://de.wikipedia.org/wiki/Straße"))
				.hasToString("https://de.wikipedia.org/wiki/Stra%C3%9Fe");
	}

	@Test
	void checksLengthAfterPercentEncoding() {
		String url = urlOfLength(2047) + "ß";
		assertThat(url).hasSize(2048);
		assertThatThrownBy(() -> validator.validate(url))
				.isInstanceOf(InvalidUrlException.class)
				.hasMessageContaining("2048");
	}

	@Test
	void allowsSameHostOnDifferentPort() {
		assertThat(validator.validate("http://localhost:9000/x")).hasToString("http://localhost:9000/x");
	}
}
