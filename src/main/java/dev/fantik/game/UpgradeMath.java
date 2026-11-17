package dev.fantik.game;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Вся математика апгрейда в одном месте, чтобы сервер и тесты считали одинаково. */
public final class UpgradeMath {

	/** Шанс и бросок хранятся с точностью до миллионной (0.0001%). */
	public static final int SCALE = 6;
	public static final int ROLL_BOUND = 1_000_000;

	private UpgradeMath() {
	}

	/**
	 * Шанс апгрейда: доля ставки в цене цели за вычетом комиссии казино.
	 * Округляется вниз — спорные доли процента остаются у заведения, как и положено.
	 */
	public static BigDecimal chance(BigDecimal stake, BigDecimal targetPrice, BigDecimal houseEdge) {
		if (stake.signum() <= 0 || targetPrice.signum() <= 0) {
			return BigDecimal.ZERO.setScale(SCALE);
		}
		return stake.multiply(BigDecimal.ONE.subtract(houseEdge))
				.divide(targetPrice, SCALE, RoundingMode.DOWN);
	}

	/** Бросок из равномерного целого 0..999999 -> число в [0, 1). */
	public static BigDecimal roll(int uniformBelowBound) {
		return BigDecimal.valueOf(uniformBelowBound, SCALE);
	}

	/** Апгрейд удался, если бросок строго меньше шанса: при шансе 0.25 выигрывают ровно 250 000 исходов из миллиона. */
	public static boolean isWin(BigDecimal roll, BigDecimal chance) {
		return roll.compareTo(chance) < 0;
	}
}
