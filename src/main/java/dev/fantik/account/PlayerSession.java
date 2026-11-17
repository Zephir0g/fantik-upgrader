package dev.fantik.account;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * Вход в аккаунт с одного браузера. В cookie лежит случайный токен, а в базе — только его SHA-256:
 * утёкшая база не даёт войти ни в один аккаунт.
 */
@Entity
@Table(name = "player_session", indexes = @Index(name = "idx_player_session_account", columnList = "account_id"))
public class PlayerSession {

	@Id
	@Column(name = "token_hash", length = 64)
	private String tokenHash;

	@Column(name = "account_id", nullable = false)
	private Long accountId;

	@Column(nullable = false)
	private Instant createdAt;

	@Column(nullable = false)
	private Instant expiresAt;

	protected PlayerSession() {
	}

	public PlayerSession(String tokenHash, Long accountId, Instant createdAt, Instant expiresAt) {
		this.tokenHash = tokenHash;
		this.accountId = accountId;
		this.createdAt = createdAt;
		this.expiresAt = expiresAt;
	}

	public String getTokenHash() {
		return tokenHash;
	}

	public Long getAccountId() {
		return accountId;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}
}
