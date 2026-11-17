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

/**
 * Виртуальный предмет в инвентаре забега. Цена здесь не хранится — она всегда берётся с рынка,
 * {@code acquiredPrice} нужна только чтобы показать, сколько предмет стоил при получении.
 */
@Entity
@Table(name = "inventory_item", indexes = @Index(name = "idx_inventory_item_run", columnList = "run_id"))
public class InventoryItem {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "run_id", nullable = false)
	private Long runId;

	@Column(nullable = false, length = 255)
	private String marketHashName;

	@Column(length = 700)
	private String imageUrl;

	@Column(length = 9)
	private String rarityColor;

	@Column(nullable = false, precision = 14, scale = 2)
	private BigDecimal acquiredPrice;

	/** Имя {@link ItemOrigin}; строкой по той же причине, что и статус в {@link GameRun}. */
	@Column(nullable = false, length = 16)
	private String origin;

	@Column(nullable = false)
	private Instant acquiredAt;

	protected InventoryItem() {
	}

	public InventoryItem(Long runId, String marketHashName, String imageUrl, String rarityColor,
			BigDecimal acquiredPrice, ItemOrigin origin) {
		this.runId = runId;
		this.marketHashName = marketHashName;
		this.imageUrl = imageUrl;
		this.rarityColor = rarityColor;
		this.acquiredPrice = acquiredPrice;
		this.origin = origin.name();
		this.acquiredAt = Instant.now();
	}

	public Long getId() {
		return id;
	}

	public Long getRunId() {
		return runId;
	}

	public String getMarketHashName() {
		return marketHashName;
	}

	public String getImageUrl() {
		return imageUrl;
	}

	public String getRarityColor() {
		return rarityColor;
	}

	public BigDecimal getAcquiredPrice() {
		return acquiredPrice;
	}

	public ItemOrigin getOrigin() {
		return ItemOrigin.valueOf(origin);
	}

	public Instant getAcquiredAt() {
		return acquiredAt;
	}
}
