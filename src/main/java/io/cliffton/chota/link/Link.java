package io.cliffton.chota.link;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "link")
public class Link {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false, unique = true, length = CodeGenerator.CODE_LENGTH,
			columnDefinition = "char(" + CodeGenerator.CODE_LENGTH + ")")
	@JdbcTypeCode(SqlTypes.CHAR)
	private String code;

	@Column(nullable = false, length = 2048)
	private String url;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "expires_at")
	private Instant expiresAt;

	protected Link() {
	}

	private Link(String code, String url, Instant createdAt, Instant expiresAt) {
		this.code = code;
		this.url = url;
		this.createdAt = createdAt;
		this.expiresAt = expiresAt;
	}

	public static Link of(String code, String url, Instant createdAt, Instant expiresAt) {
		return new Link(code, url, createdAt, expiresAt);
	}

	public Long getId() {
		return id;
	}

	public String getCode() {
		return code;
	}

	public String getUrl() {
		return url;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public boolean isExpired(Instant now) {
		return expiresAt != null && !expiresAt.isAfter(now);
	}
}
