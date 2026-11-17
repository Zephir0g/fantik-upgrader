package dev.fantik.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class CrashMathTest {

	private static final BigDecimal NO_EDGE = BigDecimal.ZERO;
	private static final BigDecimal MAX = new BigDecimal("1000");
	private static final double GROWTH = 0.07;

	@Test
	void crashPointIsInverseOfTheUniformDraw() {
		// u = 0.5 -> 1 / 0.5 = 2.00
		assertThat(CrashMath.crashPoint(499_999_999, NO_EDGE, MAX)).isEqualByComparingTo("2.00");
		// u = 0.1 -> 10.00
		assertThat(CrashMath.crashPoint(99_999_999, NO_EDGE, MAX)).isEqualByComparingTo("10.00");
	}

	@Test
	void houseEdgeScalesTheCrashPointDown() {
		assertThat(CrashMath.crashPoint(499_999_999, new BigDecimal("0.03"), MAX)).isEqualByComparingTo("1.94");
	}

	@Test
	void crashPointNeverLeavesTheAllowedRange() {
		// u = 1: множитель был бы 0.95 — ракета падает сразу, на 1.00
		assertThat(CrashMath.crashPoint(CrashMath.UNIFORM_BOUND - 1, new BigDecimal("0.05"), MAX))
				.isEqualByComparingTo("1.00");
		// u почти 0: множитель в миллиард упирается в потолок
		assertThat(CrashMath.crashPoint(0, NO_EDGE, MAX)).isEqualByComparingTo("1000.00");
	}

	@Test
	void chanceToReachAMultiplierIsOneMinusEdgeOverMultiplier() {
		BigDecimal edge = new BigDecimal("0.05");
		BigDecimal two = new BigDecimal("2.00");
		BigDecimal ten = new BigDecimal("10.00");
		int samples = 0;
		int reachedTwo = 0;
		int reachedTen = 0;
		for (int n = 0; n < CrashMath.UNIFORM_BOUND; n += 1000) {
			BigDecimal point = CrashMath.crashPoint(n, edge, MAX);
			samples++;
			reachedTwo += point.compareTo(two) >= 0 ? 1 : 0;
			reachedTen += point.compareTo(ten) >= 0 ? 1 : 0;
		}
		// (1 - 0.05) / 2 = 47.5% и (1 - 0.05) / 10 = 9.5%
		assertThat(reachedTwo / (double) samples).isBetween(0.4749, 0.4751);
		assertThat(reachedTen / (double) samples).isBetween(0.0949, 0.0951);
	}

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
