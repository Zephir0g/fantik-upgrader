package dev.fantik.progress;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Прогресс игрока поверх всех забегов: опыт и счётчики для достижений. Строка заводится при
 * первом действии в игре, а не при визите — поисковые роботы её не создают.
 */
@Entity
@Table(name = "player_profile")
public class PlayerProfile {

	@Id
	@Column(length = 36)
	private String playerId;

	@Column(nullable = false)
	private long xp;

	@Column(nullable = false)
	private int upgrades;

	@Column(nullable = false)
	private int upgradeWins;

	@Column(nullable = false)
	private int winStreak;

	@Column(nullable = false)
	private int bestWinStreak;

	@Column(nullable = false)
	private int crashRounds;

	@Column(nullable = false)
	private int crashCashouts;

	@Column(precision = 10, scale = 2)
	private BigDecimal bestCashout;

	protected PlayerProfile() {
	}

	public PlayerProfile(String playerId) {
		this.playerId = playerId;
	}

	void addXp(long amount) {
		this.xp += amount;
	}

	void recordUpgrade(boolean won) {
		upgrades++;
		if (won) {
			upgradeWins++;
			winStreak++;
			bestWinStreak = Math.max(bestWinStreak, winStreak);
		}
		else {
			winStreak = 0;
		}
	}

	void recordCrashRound() {
		crashRounds++;
	}

	void recordCashout(BigDecimal multiplier) {
		crashCashouts++;
		if (bestCashout == null || multiplier.compareTo(bestCashout) > 0) {
			bestCashout = multiplier;
		}
	}

	public int spins() {
		return upgrades + crashRounds;
	}

	public String getPlayerId() {
		return playerId;
	}

	public long getXp() {
		return xp;
	}

	public int getUpgrades() {
		return upgrades;
	}

	public int getUpgradeWins() {
		return upgradeWins;
	}

	public int getWinStreak() {
		return winStreak;
	}

	public int getBestWinStreak() {
		return bestWinStreak;
	}

	public int getCrashRounds() {
		return crashRounds;
	}

	public int getCrashCashouts() {
		return crashCashouts;
	}

	public BigDecimal getBestCashout() {
		return bestCashout;
	}
}
