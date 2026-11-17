package dev.fantik.progress;

import java.math.BigDecimal;

/** Прогресс игрока глазами интерфейса. */
public final class ProgressViews {

	private ProgressViews() {
	}

	/**
	 * Уровень и опыт. Уровень растёт всё медленнее: с уровня L на L+1 нужно 100·L опыта.
	 *
	 * @param levelXp   опыт, набранный на текущем уровне
	 * @param levelSize сколько опыта нужно, чтобы перейти на следующий
	 */
	public record Profile(int level, long xp, long levelXp, long levelSize, int unlocked, int total, int spins,
			int bestWinStreak, BigDecimal bestCashout) {

		public int levelPercent() {
			return levelSize == 0 ? 0 : (int) Math.min(100, levelXp * 100 / levelSize);
		}

		public static Profile empty() {
			return of(0, 0, 0, 0, null);
		}

		static Profile of(long xp, int unlocked, int spins, int bestWinStreak, BigDecimal bestCashout) {
			// Уровень L (с нуля) достигнут, когда xp >= 50·L·(L+1)
			int level = (int) Math.floor((Math.sqrt(1 + 8.0 * xp / 100) - 1) / 2);
			long levelStart = 50L * level * (level + 1);
			long levelSize = 100L * (level + 1);
			return new Profile(level + 1, xp, xp - levelStart, levelSize, unlocked, Achievement.values().length,
					spins, bestWinStreak, bestCashout);
		}
	}

	/** Свежеоткрытое достижение — для всплывающего уведомления. */
	public record Unlock(String code, String icon, String title, String description, String rewardName,
			String rewardImage, BigDecimal rewardPrice) {
	}

	/** Строка на странице достижений. */
	public record Entry(String code, String group, String icon, String title, String description,
			int rewardPercent, boolean unlocked, Long unlockedAtMs, String rewardName, BigDecimal rewardPrice) {
	}
}
