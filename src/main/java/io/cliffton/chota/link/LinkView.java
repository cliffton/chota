package io.cliffton.chota.link;

import java.net.URI;
import java.time.Instant;

public record LinkView(String code, URI shortUrl, URI url, Instant createdAt, Instant expiresAt) {
}
