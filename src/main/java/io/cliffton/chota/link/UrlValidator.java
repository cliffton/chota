package io.cliffton.chota.link;

import io.cliffton.chota.config.ChotaProperties;
import java.net.URI;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** Validates and normalizes URLs submitted for shortening. */
@Component
public class UrlValidator {

	static final int MAX_LENGTH = 2048;

	private final URI baseUrl;

	public UrlValidator(ChotaProperties props) {
		this.baseUrl = props.baseUrl();
	}

	public URI validate(String raw) {
		if (raw == null || raw.isBlank()) {
			throw new InvalidUrlException("URL must not be blank");
		}
		String trimmed = raw.strip();
		if (trimmed.length() > MAX_LENGTH) {
			throw new InvalidUrlException("URL is longer than " + MAX_LENGTH + " characters");
		}
		URI uri;
		try {
			uri = URI.create(trimmed);
		} catch (IllegalArgumentException e) {
			throw new InvalidUrlException("URL is not valid");
		}
		String scheme = uri.getScheme();
		if (scheme == null) {
			throw new InvalidUrlException("URL must be absolute");
		}
		scheme = scheme.toLowerCase(Locale.ROOT);
		if (!scheme.equals("http") && !scheme.equals("https")) {
			throw new InvalidUrlException("URL scheme must be http or https");
		}
		String host = uri.getHost();
		if (host == null || host.isBlank()) {
			throw new InvalidUrlException("URL must have a host");
		}
		if (host.equalsIgnoreCase(baseUrl.getHost()) && effectivePort(scheme, uri.getPort()) == effectivePort(baseUrl)) {
			throw new InvalidUrlException("URL must not point at this shortener");
		}
		// Percent-encode any non-ASCII characters so the stored URL and the Location header are
		// plain ASCII, exactly what a browser would request. The limit applies to the encoded form.
		String normalized = URI.create(scheme + trimmed.substring(trimmed.indexOf(':'))).toASCIIString();
		if (normalized.length() > MAX_LENGTH) {
			throw new InvalidUrlException("URL is longer than " + MAX_LENGTH + " characters once encoded");
		}
		return URI.create(normalized);
	}

	private static int effectivePort(URI uri) {
		return effectivePort(uri.getScheme().toLowerCase(Locale.ROOT), uri.getPort());
	}

	private static int effectivePort(String scheme, int port) {
		if (port != -1) {
			return port;
		}
		return scheme.equals("https") ? 443 : 80;
	}
}
