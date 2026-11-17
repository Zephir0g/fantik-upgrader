package dev.fantik.game.model;

import java.math.BigDecimal;
import java.time.Instant;

import dev.fantik.market.SteamGame;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * Один забег: от стартового набора до цели, банкротства или сдачи.
 *
 * <p>Режим и статус лежат в базе обычными строками, а не полями-перечислениями. Под перечисление
 * Hibernate заводит нативный ENUM или CHECK-ограничение со списком значений; первое не даёт
 * добавить новое значение при {@code ddl-auto=update}, второе в H2 ломает вставку, как только
 * закроется соединение, которым создавали таблицу (через полчаса работы приложения).
 */
@Entity
@Table(name = "game_run", indexes = @Index(name = "idx_game_run_player", columnList = "player_id"))
public class GameRun {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "player_id", nullable = false, length = 36)
	private String playerId;

	/**
	 * Код {@link SteamGame}: предметами какой игры идёт забег. Пусто у забегов, начатых до появления
	 * Dota 2, — это CS2.
	 */
	@Column(name = "steam_game", length = 8)
	private String steamGame;

	/** Имя {@link GameMode}. Строкой — см. комментарий к классу. */
	@Column(name = "game_mode", nullable = false, length = 16)
	private String mode;

	/** Идентификатор пресета сложности (только для рогалика). */
	@Column(length = 32)
	private String difficulty;

	/** Имя {@link RunStatus}. */
	@Column(name = "run_status", nullable = false, length = 16)
	private String status;

	@Column(nullable = false, precision = 14, scale = 2)
	private BigDecimal goal;

	@Column(nullable = false, precision = 14, scale = 2)
	private BigDecimal startWorth;

	/** Свободные фантики: сдача со стартового набора и выручка от продажи скинов. */
	@Column(nullable = false, precision = 14, scale = 2)
	private BigDecimal balance;

	@Column(nullable = false, precision = 6, scale = 4)
	private BigDecimal houseEdge;

	@Column(nullable = false, precision = 14, scale = 2)
	private BigDecimal peakWorth;

	/** Капитал на момент последнего пересчёта; после завершения забега — итоговый. */
	@Column(nullable = false, precision = 14, scale = 2)
	private BigDecimal lastWorth;

	@Column(nullable = false)
	private int upgrades;

	@Column(nullable = false)
	private int wins;

	@Column(length = 20)
	private String steamId;

	@Column(length = 128)
	private String steamName;

	@Column(nullable = false)
	private Instant startedAt;

	private Instant finishedAt;

	/**
	 * Сид сервера для следующего раунда "Креша". Хранится в секрете, игроку заранее показывается
	 * только его SHA-256 — так сервер обязуется не менять исход после ставки.
	 */
	@Column(length = 64)
	private String crashSeed;

	/** Номер последнего раунда "Креша" в этом забеге; входит в формулу точки падения. */
	private Integer crashNonce;

	protected GameRun() {
	}

	public GameRun(String playerId, GameMode mode, String difficulty, BigDecimal goal, BigDecimal startWorth,
			BigDecimal balance, BigDecimal houseEdge) {
		this(playerId, SteamGame.CS2, mode, difficulty, goal, startWorth, balance, houseEdge);
	}

	public GameRun(String playerId, SteamGame game, GameMode mode, String difficulty, BigDecimal goal,
			BigDecimal startWorth, BigDecimal balance, BigDecimal houseEdge) {
		this.playerId = playerId;
		this.steamGame = game.code();
		this.mode = mode.name();
		this.difficulty = difficulty;
		this.status = RunStatus.ACTIVE.name();
		this.goal = goal;
		this.startWorth = startWorth;
		this.balance = balance;
		this.houseEdge = houseEdge;
		this.peakWorth = startWorth;
		this.lastWorth = startWorth;
		this.startedAt = Instant.now();
	}

	/** Сид следующего раунда; заводится при первом обращении. */
	public String crashSeed(java.util.function.Supplier<String> generator) {
		if (crashSeed == null) {
			crashSeed = generator.get();
		}
		return crashSeed;
	}

	/** Сид израсходован раундом — следующий раунд получит новый. */
	public void rotateCrashSeed(String next) {
		this.crashSeed = next;
	}

	public long nextCrashNonce() {
		this.crashNonce = (crashNonce == null ? 0 : crashNonce) + 1;
		return crashNonce;
	}

	public boolean isActive() {
		return getStatus() == RunStatus.ACTIVE;
	}

	public void credit(BigDecimal amount) {
		this.balance = this.balance.add(amount);
	}

	public void debit(BigDecimal amount) {
		this.balance = this.balance.subtract(amount);
	}

	public void recordUpgrade(boolean won) {
		this.upgrades++;
		if (won) {
			this.wins++;
		}
	}

	/** Запоминает текущий капитал и обновляет рекорд забега. */
	public void observeWorth(BigDecimal worth) {
		this.lastWorth = worth;
		if (worth.compareTo(peakWorth) > 0) {
			this.peakWorth = worth;
		}
	}

	public void finish(RunStatus finalStatus) {
		this.status = finalStatus.name();
		this.finishedAt = Instant.now();
	}

	public void linkSteamProfile(String steamId, String steamName) {
		this.steamId = steamId;
		this.steamName = steamName;
	}

	public Long getId() {
		return id;
	}

	/** Игра забега; у забегов, начатых до появления Dota 2, — CS2. */
	public SteamGame getSteamGame() {
		return SteamGame.fromCode(steamGame);
	}

	public String getPlayerId() {
		return playerId;
	}

	public GameMode getMode() {
		return GameMode.valueOf(mode);
	}

	public String getDifficulty() {
		return difficulty;
	}

	public RunStatus getStatus() {
		return RunStatus.valueOf(status);
	}

	public BigDecimal getGoal() {
		return goal;
	}

	public BigDecimal getStartWorth() {
		return startWorth;
	}

	public BigDecimal getBalance() {
		return balance;
	}

	public BigDecimal getHouseEdge() {
		return houseEdge;
	}

	public BigDecimal getPeakWorth() {
		return peakWorth;
	}

	public BigDecimal getLastWorth() {
		return lastWorth;
	}

	public int getUpgrades() {
		return upgrades;
	}

	public int getWins() {
		return wins;
	}

	public String getSteamId() {
		return steamId;
	}

	public String getSteamName() {
		return steamName;
	}

	public Instant getStartedAt() {
		return startedAt;
	}

	public Instant getFinishedAt() {
		return finishedAt;
	}
}
