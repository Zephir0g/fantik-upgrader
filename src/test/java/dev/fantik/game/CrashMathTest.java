package dev.fantik.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/** Время и деньги "Креша". Распределение точки падения проверяет {@link ProvablyFairTest}. */
class CrashMathTest {

	private static final double GROWTH = 0.07;

	@Test
	void multiplierStartsAtOneAndDoublesInAboutTenSeconds() {
		assertThat(CrashMath.multiplierAt(0, GROWTH)).isEqualByComparingTo("1.00");
		assertThat(CrashMath.multiplierAt(9_902, GROWTH)).isEqualByComparingTo("1.99");
		assertThat(CrashMath.multiplierAt(9_903, GROWTH)).isEqualByComparingTo("2.00");
	}

	@Test
	void timeToReachIsConsistentWithTheMultiplierCurve() {
		assertThat(CrashMath.timeToReachMs(BigDecimal.ONE, GROWTH)).isZero();
		for (String value : new String[] { "1.01", "1.50", "2.00", "3.33", "10.00", "57.21", "100.00" }) {
			BigDecimal multiplier = new BigDecimal(value);
			long reachedAt = CrashMath.timeToReachMs(multiplier, GROWTH);
			// В миллисекунду достижения на табло ровно этот множитель, миллисекундой раньше — ещё меньше
			assertThat(CrashMath.multiplierAt(reachedAt, GROWTH)).isEqualByComparingTo(multiplier);
			assertThat(CrashMath.multiplierAt(reachedAt - 1, GROWTH)).isLessThan(multiplier);
		}
	}

	@Test
	void payoutIsRoundedDownToACent() {
		assertThat(CrashMath.payout(new BigDecimal("3.33"), new BigDecimal("1.57"))).isEqualByComparingTo("5.22");
	}
}
