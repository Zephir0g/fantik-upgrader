package dev.fantik.account;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Аккаунт — ник и пароль поверх обычного игрока. Все забеги, уровень и достижения по-прежнему
 * привязаны к {@code playerId}; аккаунт лишь позволяет вернуться к нему с другого браузера.
 */
@Entity
@Table(name = "player_account", uniqueConstraints = {
		@UniqueConstraint(name = "uk_player_account_login", columnNames = "login_key"),
		@UniqueConstraint(name = "uk_player_account_player", columnNames = "player_id") })
public class Account {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** Ник как его ввёл игрок — для показа. */
	@Column(nullable = false, length = 20)
	private String username;

	/** Ник в нижнем регистре: «Fantik» и «fantik» — один и тот же аккаунт. */
	@Column(name = "login_key", nullable = false, length = 20)
	private String loginKey;

	@Column(name = "password_hash", nullable = false, length = 100)
	private String passwordHash;

	@Column(name = "player_id", nullable = false, length = 36)
	private String playerId;

	@Column(nullable = false)
	private Instant createdAt;

	protected Account() {
	}

	public Account(String username, String loginKey, String passwordHash, String playerId, Instant createdAt) {
		this.username = username;
		this.loginKey = loginKey;
		this.passwordHash = passwordHash;
		this.playerId = playerId;
		this.createdAt = createdAt;
	}

	public Long getId() {
		return id;
	}

	public String getUsername() {
		return username;
	}

	public String getLoginKey() {
		return loginKey;
	}

	public String getPasswordHash() {
		return passwordHash;
	}

	public String getPlayerId() {
		return playerId;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}
}
