package dev.fantik.progress;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Открытое достижение игрока и выданная за него награда. */
@Entity
@Table(name = "player_achievement",
		uniqueConstraints = @UniqueConstraint(name = "uk_player_achievement", columnNames = { "player_id", "code" }),
		indexes = @Index(name = "idx_player_achievement_player", columnList = "player_id"))
public class PlayerAchievement {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "player_id", nullable = false, length = 36)
	private String playerId;

	/** Имя {@link Achievement}; строкой, как и остальные перечисления в базе. */
	@Column(nullable = false, length = 32)
	private String code;

	@Column(nullable = false)
	private Instant unlockedAt;

	private Long runId;

	@Column(length = 255)
	private String rewardName;

	@Column(length = 700)
	private String rewardImage;

	@Column(precision = 14, scale = 2)
	private BigDecimal rewardPrice;

	/** Игрок уже видел всплывающее уведомление. */
	@Column(nullable = false)
	private boolean notified;

	protected PlayerAchievement() {
	}

	public PlayerAchievement(String playerId, Achievement achievement, Long runId) {
		this.playerId = playerId;
		this.code = achievement.name();
		this.unlockedAt = Instant.now();
		this.runId = runId;
	}

	void reward(String name, String image, BigDecimal price) {
		this.rewardName = name;
		this.rewardImage = image;
		this.rewardPrice = price;
	}

	void markNotified() {
		this.notified = true;
	}

	public Achievement achievement() {
		return Achievement.valueOf(code);
	}

	public Long getId() {
		return id;
	}

	public String getPlayerId() {
		return playerId;
	}

	public String getCode() {
		return code;
	}

	public Instant getUnlockedAt() {
		return unlockedAt;
	}

	public Long getRunId() {
		return runId;
	}

	public String getRewardName() {
		return rewardName;
	}

	public String getRewardImage() {
		return rewardImage;
	}

	public BigDecimal getRewardPrice() {
		return rewardPrice;
	}

	public boolean isNotified() {
		return notified;
	}
}
