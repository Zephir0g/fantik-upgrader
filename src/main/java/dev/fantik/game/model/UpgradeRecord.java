package dev.fantik.game.model;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** Запись об одном вращении рулетки: что поставили, на что, с каким шансом и что выпало. */
@Entity
@Table(name = "upgrade_record", indexes = @Index(name = "idx_upgrade_record_run", columnList = "run_id"))
public class UpgradeRecord {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "run_id", nullable = false)
	private Long runId;

	@Column(nullable = false, precision = 14, scale = 2)
	private BigDecimal stake;

	/** Короткое описание ставки для ленты истории. */
	@Column(nullable = false, length = 300)
	private String stakeLabel;

	@Column(nullable = false, length = 255)
	private String targetName;

	@Column(length = 700)
	private String targetImage;

	@Column(length = 9)
	private String targetRarityColor;

	@Column(nullable = false, precision = 14, scale = 2)
	private BigDecimal targetPrice;

	@Column(nullable = false, precision = 8, scale = 6)
	private BigDecimal chance;

	@Column(name = "roll_value", nullable = false, precision = 8, scale = 6)
	private BigDecimal roll;

	@Column(nullable = false)
	private boolean success;

	@Column(nullable = false)
	private Instant createdAt;

	protected UpgradeRecord() {
	}

	public UpgradeRecord(Long runId, BigDecimal stake, String stakeLabel, String targetName, String targetImage,
			String targetRarityColor, BigDecimal targetPrice, BigDecimal chance, BigDecimal roll, boolean success) {
		this.runId = runId;
		this.stake = stake;
		this.stakeLabel = stakeLabel;
		this.targetName = targetName;
		this.targetImage = targetImage;
		this.targetRarityColor = targetRarityColor;
		this.targetPrice = targetPrice;
		this.chance = chance;
		this.roll = roll;
		this.success = success;
		this.createdAt = Instant.now();
	}

	public Long getId() {
		return id;
	}

	public Long getRunId() {
		return runId;
	}

	public BigDecimal getStake() {
		return stake;
	}

	public String getStakeLabel() {
		return stakeLabel;
	}

	public String getTargetName() {
		return targetName;
	}

	public String getTargetImage() {
		return targetImage;
	}

	public String getTargetRarityColor() {
		return targetRarityColor;
	}

	public BigDecimal getTargetPrice() {
		return targetPrice;
	}

	public BigDecimal getChance() {
		return chance;
	}

	public BigDecimal getRoll() {
		return roll;
	}

	public boolean isSuccess() {
		return success;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}
}
