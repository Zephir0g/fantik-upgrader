package dev.fantik.game;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Время и деньги в "Креше". Сама точка падения считается в {@link ProvablyFair}: шанс долететь
 * до множителя m там равен (1 &minus; комиссия) / m, поэтому, на каком бы множителе игрок ни
 * забирал, в среднем он получает (1 &minus; комиссия) от ставки — ровно как в апгрейде.
 */
public final class CrashMath {

	private CrashMath() {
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

	/** Выигрыш: ставка на множитель, вниз до цента. */
	public static BigDecimal payout(BigDecimal stake, BigDecimal multiplier) {
		return stake.multiply(multiplier).setScale(2, RoundingMode.DOWN);
	}
}
