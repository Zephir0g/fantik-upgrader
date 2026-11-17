package dev.fantik.game.model;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * Один полёт ракеты. Точка падения {@code crashPoint} определяется в момент старта из сидов
 * (см. {@code ProvablyFair}) и до конца раунда известна только серверу; всё остальное — летит ли
 * ракета, какой сейчас множитель — вычисляется из времени старта, поэтому раунд доигрывается
 * правильно, даже если игрок закрыл вкладку.
 *
 * <p>Новые колонки допускают null: в базах ранних версий уже есть раунды без сидов и призов.
 */
@Entity
@Table(name = "crash_round", indexes = @Index(name = "idx_crash_round_run", columnList = "run_id"))
public class CrashRound {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "run_id", nullable = false)
	private Long runId;

	@Column(nullable = false, precision = 14, scale = 2)
	private BigDecimal stake;

	@Column(nullable = false, length = 300)
	private String stakeLabel;

	/** Множитель, на котором ракета падает. */
	@Column(nullable = false, precision = 10, scale = 2)
	private BigDecimal crashPoint;

	/** Множитель автовывода, если игрок его задал. */
	@Column(precision = 10, scale = 2)
	private BigDecimal autoCashout;

	/** Имя {@link CrashStatus}; строкой по той же причине, что и статус в {@link GameRun}. */
	@Column(name = "round_status", nullable = false, length = 16)
	private String status;

	@Column(precision = 10, scale = 2)
	private BigDecimal cashoutMultiplier;

	/** Выигрыш в долларах: ставка на множитель. На него сразу покупается скин. */
	@Column(precision = 14, scale = 2)
	private BigDecimal payout;

	@Column(nullable = false)
	private long startedAtMs;

	private Long finishedAtMs;

	// ---- доказуемая честность ----

	/** Секретный сид сервера; раскрывается игроку, когда раунд закончен. */
	@Column(length = 64)
	private String serverSeed;

	@Column(length = 64)
	private String serverSeedHash;

	@Column(length = 64)
	private String clientSeed;

	private Long nonce;

	// ---- приз ----

	/** Скин, купленный на выигрыш (null — выигрыша не было или он меньше самого дешёвого скина). */
	private Long prizeItemId;

	@Column(length = 255)
	private String prizeName;

	@Column(length = 700)
	private String prizeImage;

	@Column(length = 9)
	private String prizeRarityColor;

	@Column(precision = 14, scale = 2)
	private BigDecimal prizePrice;

	/** Сдача: выигрыш минус цена приза, зачислена на баланс. */
	@Column(precision = 14, scale = 2)
	private BigDecimal prizeChange;

	protected CrashRound() {
	}

	public CrashRound(Long runId, BigDecimal stake, String stakeLabel, BigDecimal crashPoint, BigDecimal autoCashout,
			long startedAtMs, String serverSeed, String serverSeedHash, String clientSeed, long nonce) {
		this.runId = runId;
		this.stake = stake;
		this.stakeLabel = stakeLabel;
		this.crashPoint = crashPoint;
		this.autoCashout = autoCashout;
		this.status = CrashStatus.FLYING.name();
		this.startedAtMs = startedAtMs;
		this.serverSeed = serverSeed;
		this.serverSeedHash = serverSeedHash;
		this.clientSeed = clientSeed;
		this.nonce = nonce;
	}

	public boolean isFlying() {
		return getStatus() == CrashStatus.FLYING;
	}

	public void cashOut(BigDecimal multiplier, BigDecimal payout, long atMs) {
		this.status = CrashStatus.CASHED.name();
		this.cashoutMultiplier = multiplier;
		this.payout = payout;
		this.finishedAtMs = atMs;
	}

	public void awardPrize(InventoryItem item, BigDecimal change) {
		this.prizeItemId = item.getId();
		this.prizeName = item.getMarketHashName();
		this.prizeImage = item.getImageUrl();
		this.prizeRarityColor = item.getRarityColor();
		this.prizePrice = item.getAcquiredPrice();
		this.prizeChange = change;
	}

	public void crash(long atMs) {
		this.status = CrashStatus.CRASHED.name();
		this.payout = BigDecimal.ZERO.setScale(2);
		this.finishedAtMs = atMs;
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

	public BigDecimal getCrashPoint() {
		return crashPoint;
	}

	public BigDecimal getAutoCashout() {
		return autoCashout;
	}

	public CrashStatus getStatus() {
		return CrashStatus.valueOf(status);
	}

	public BigDecimal getCashoutMultiplier() {
		return cashoutMultiplier;
	}

	public BigDecimal getPayout() {
		return payout;
	}

	public long getStartedAtMs() {
		return startedAtMs;
	}

	public Long getFinishedAtMs() {
		return finishedAtMs;
	}

	public String getServerSeed() {
		return serverSeed;
	}

	public String getServerSeedHash() {
		return serverSeedHash;
	}

	public String getClientSeed() {
		return clientSeed;
	}

	public Long getNonce() {
		return nonce;
	}

	public Long getPrizeItemId() {
		return prizeItemId;
	}

	public String getPrizeName() {
		return prizeName;
	}

	public String getPrizeImage() {
		return prizeImage;
	}

	public String getPrizeRarityColor() {
		return prizeRarityColor;
	}

	public BigDecimal getPrizePrice() {
		return prizePrice;
	}

	public BigDecimal getPrizeChange() {
		return prizeChange;
	}
}
