package dev.fantik.game;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Математика "Креша".
 *
 * <p>Точка падения X распределена так, что P(X &ge; m) = (1 &minus; комиссия) / m для любого множителя m
 * с двумя знаками. Значит, на каком бы множителе игрок ни забирал, в среднем он получает
 * (1 &minus; комиссия) от ставки — ровно как в апгрейде. При комиссии 3% каждый 33-й раунд ракета
 * падает сразу, на 1.00.
 */
public final class CrashMath {

	/** Число равновероятных исходов генератора. */
	public static final int UNIFORM_BOUND = 1_000_000_000;

	private static final BigDecimal BOUND = BigDecimal.valueOf(UNIFORM_BOUND);

	private CrashMath() {
	}

	/**
	 * Точка падения из равномерного целого {@code 0..UNIFORM_BOUND-1}: (1 &minus; комиссия) / u,
	 * где u = (n + 1) / BOUND лежит в (0, 1]. Округляется вниз до сотых, не ниже 1.00 и не выше потолка.
	 */
	public static BigDecimal crashPoint(int uniformBelowBound, BigDecimal houseEdge, BigDecimal maxMultiplier) {
		BigDecimal raw = BigDecimal.ONE.subtract(houseEdge).multiply(BOUND)
				.divide(BigDecimal.valueOf(uniformBelowBound + 1L), 2, RoundingMode.DOWN);
		return raw.max(BigDecimal.ONE).min(maxMultiplier).setScale(2, RoundingMode.DOWN);
	}

	/** Множитель через {@code elapsedMs} после старта: e^(growth * t), вниз до сотых. */
	public static BigDecimal multiplierAt(long elapsedMs, double growthPerSecond) {
		double multiplier = Math.exp(growthPerSecond * Math.max(0, elapsedMs) / 1000.0);
		return BigDecimal.valueOf(multiplier).setScale(2, RoundingMode.DOWN).max(BigDecimal.ONE.setScale(2));
	}

	/** Через сколько миллисекунд после старта множитель дорастает до заданного. */
	public static long timeToReachMs(BigDecimal multiplier, double growthPerSecond) {
		if (multiplier.compareTo(BigDecimal.ONE) <= 0) {
			return 0;
		}
		return (long) Math.ceil(Math.log(multiplier.doubleValue()) / growthPerSecond * 1000.0);
	}

	/** Выплата: ставка на множитель, вниз до цента. */
	public static BigDecimal payout(BigDecimal stake, BigDecimal multiplier) {
		return stake.multiply(multiplier).setScale(2, RoundingMode.DOWN);
	}
}
